import Foundation
import StripeTerminal

/// La connexion d'un poste de caisse, telle qu'Adion la donne à votre serveur
/// (`POST /v1/pay/terminal/connection-token`). `AdionConnection(json:)` lit la réponse telle quelle.
public struct AdionConnection {
    public let secret: String
    public let readerLocationId: String
    public let onBehalfOf: String?
    public let merchantDisplayName: String?

    public init(secret: String, readerLocationId: String, onBehalfOf: String? = nil, merchantDisplayName: String? = nil) {
        self.secret = secret
        self.readerLocationId = readerLocationId
        self.onBehalfOf = onBehalfOf
        self.merchantDisplayName = merchantDisplayName
    }

    /// La réponse de `POST /v1/pay/terminal/connection-token`, telle quelle.
    public init(json: Data) throws {
        guard let body = try JSONSerialization.jsonObject(with: json) as? [String: Any],
              let secret = body["secret"] as? String else {
            throw AdionTerminalError(code: .generic, message: "Réponse de connexion illisible.")
        }
        self.init(
            secret: secret,
            readerLocationId: body["reader_location_id"] as? String ?? "",
            onBehalfOf: body["on_behalf_of"] as? String,
            merchantDisplayName: body["merchant_display_name"] as? String
        )
    }
}

/// Demande à votre serveur la connexion du poste. Votre serveur appelle
/// `POST /v1/pay/terminal/connection-token` avec le jeton de son application Adion :
/// le secret de l'application ne vit jamais dans le téléphone.
public protocol AdionConnectionProvider: AnyObject {
    func fetchConnection() async throws -> AdionConnection
}

/// Une erreur d'Adion Terminal, avec un code stable, le même sur iOS, Android et React Native.
public struct AdionTerminalError: Error, LocalizedError {
    public enum Code: String {
        case notInitialized = "not_initialized"
        case notConnected = "not_connected"
        case unsupportedDevice = "unsupported_device"
        case permissions
        case locationMissing = "location_missing"
        case connectionFailed = "connection_failed"
        case canceled
        case declined
        case network
        case notCompleted = "not_completed"
        case generic
    }

    public let code: Code
    public let message: String
    public var errorDescription: String? { message }

    /// Traduit une erreur du moteur de paiement en code Adion, sans jamais nommer le moteur.
    static func from(_ error: Error) -> AdionTerminalError {
        let ns = error as NSError
        let code: Code
        switch ErrorCode.Code(rawValue: ns.code) {
        case .canceled?: code = .canceled
        case .declinedByStripeAPI?, .declinedByReader?: code = .declined
        case .tapToPayReaderTOSAcceptanceRequiresiCloudSignIn?, .unsupportedMobileDeviceConfiguration?, .tapToPayReaderDeviceBanned?, .tapToPayReaderMerchantBlocked?, .tapToPayReaderInvalidMerchant?:
            code = .unsupportedDevice
        case .bluetoothAccessDenied?, .locationServicesDisabled?: code = .permissions
        case .notConnectedToInternet?, .requestTimedOut?: code = .network
        default: code = .generic
        }
        return AdionTerminalError(code: code, message: AdionTerminalError.message(code))
    }

    static func message(_ code: Code) -> String {
        switch code {
        case .canceled: return "Paiement annulé."
        case .declined: return "Carte refusée."
        case .unsupportedDevice: return "Cet iPhone n'encaisse pas avec Tap to Pay."
        case .permissions: return "Autorisations manquantes."
        case .network: return "Réseau indisponible."
        case .connectionFailed: return "L'iPhone n'a pas pu se préparer à encaisser."
        default: return "Le paiement n'a pas abouti."
        }
    }
}

/// Le résultat d'un encaissement.
public enum AdionPaymentResult {
    /// La carte est débitée. Le webhook `payment.succeeded` le confirme à votre serveur.
    case succeeded
    /// Rien n'est débité : carte refusée, annulé par l'acheteur, réseau…
    case failed(code: AdionTerminalError.Code, canceled: Bool)
}

/// Adion Terminal : encaisser en présentiel sur un compte Adion Pay.
///
/// Le paiement est toujours créé par votre serveur (une session Adion Pay en `ui_mode: terminal`,
/// avec le poste de caisse) : l'application ne fait que le présenter à la carte de l'acheteur, avec
/// le secret de la session (`sdk_client_secret`). Aucune clé de paiement ne vit dans l'application.
///
/// ```swift
/// AdionTerminal.shared.initialize(provider: monServeur)
/// try await AdionTerminal.shared.connectTapToPay()
/// let result = await AdionTerminal.shared.collect(sdkClientSecret: session.sdkClientSecret)
/// ```
public final class AdionTerminal: NSObject {
    public static let shared = AdionTerminal()

    private weak var provider: AdionConnectionProvider?
    private var connection: AdionConnection?
    private var collecting: Cancelable?
    private var discovery: Cancelable?
    private var discovered: CheckedContinuation<Reader, Error>?

    private override init() {}

    /// À appeler une fois, au lancement de l'application.
    public func initialize(provider: AdionConnectionProvider) {
        self.provider = provider
        if !Terminal.isInitialized() {
            Terminal.initWithTokenProvider(TokenBridge(owner: self), delegate: nil, offlineDelegate: nil, logLevel: .none)
        }
    }

    /// L'iPhone est-il connecté et prêt à encaisser ?
    public var isConnected: Bool {
        Terminal.isInitialized() && Terminal.shared.connectionStatus == .connected
    }

    /// Prépare cet iPhone à encaisser avec Tap to Pay.
    /// - Parameter simulated: en mode essai seulement, un lecteur simulé, sans carte.
    public func connectTapToPay(simulated: Bool = false) async throws {
        guard provider != nil, Terminal.isInitialized() else {
            throw AdionTerminalError(code: .notInitialized, message: "Appelez AdionTerminal.shared.initialize() d'abord.")
        }
        if isConnected { return }
        let reader = try await discoverPhone(simulated: simulated)
        let current = try await currentConnection()
        guard !current.readerLocationId.isEmpty else {
            throw AdionTerminalError(code: .locationMissing, message: "Le poste n'a pas de lieu de vente.")
        }
        let config = try TapToPayConnectionConfigurationBuilder(delegate: self, locationId: current.readerLocationId)
            .setMerchantDisplayName(current.merchantDisplayName)
            .setOnBehalfOf(current.onBehalfOf)
            .setAutoReconnectOnUnexpectedDisconnect(true)
            .build()
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            Terminal.shared.connectReader(reader, connectionConfig: config) { _, error in
                if let error { continuation.resume(throwing: AdionTerminalError.from(error)) } else { continuation.resume() }
            }
        }
    }

    /// Présente le paiement à la carte de l'acheteur, puis le confirme.
    /// - Parameter sdkClientSecret: le `sdk_client_secret` de la session créée par votre serveur.
    public func collect(sdkClientSecret: String) async -> AdionPaymentResult {
        guard isConnected else { return .failed(code: .notConnected, canceled: false) }
        do {
            let intent: PaymentIntent = try await withCheckedThrowingContinuation { continuation in
                Terminal.shared.retrievePaymentIntent(clientSecret: sdkClientSecret) { intent, error in
                    if let intent { continuation.resume(returning: intent) } else { continuation.resume(throwing: AdionTerminalError.from(error ?? NSError())) }
                }
            }
            let collectConfig = try CollectPaymentIntentConfigurationBuilder().build()
            let confirmConfig = try ConfirmPaymentIntentConfigurationBuilder().build()
            let processed: PaymentIntent = try await withCheckedThrowingContinuation { continuation in
                self.collecting = Terminal.shared.processPaymentIntent(intent, collectConfig: collectConfig, confirmConfig: confirmConfig) { processed, error in
                    if let processed, error == nil { continuation.resume(returning: processed) } else { continuation.resume(throwing: AdionTerminalError.from(error ?? NSError())) }
                }
            }
            collecting = nil
            return processed.status == .succeeded || processed.status == .requiresCapture ? .succeeded : .failed(code: .notCompleted, canceled: false)
        } catch let error as AdionTerminalError {
            collecting = nil
            return .failed(code: error.code, canceled: error.code == .canceled)
        } catch {
            collecting = nil
            return .failed(code: .generic, canceled: false)
        }
    }

    /// Interrompt la présentation en cours (l'acheteur renonce) : `collect` rend `canceled`.
    public func cancelCollect() {
        collecting?.cancel { _ in }
    }

    /// Déconnecte l'iPhone.
    public func disconnect() async throws {
        guard Terminal.isInitialized(), Terminal.shared.connectedReader != nil else { return }
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            Terminal.shared.disconnectReader { error in
                if let error { continuation.resume(throwing: AdionTerminalError.from(error)) } else { continuation.resume() }
            }
        }
    }

    // MARK: - interne

    func currentConnection() async throws -> AdionConnection {
        if let connection { return connection }
        return try await fetchConnection()
    }

    func fetchConnection() async throws -> AdionConnection {
        guard let provider else {
            throw AdionTerminalError(code: .notInitialized, message: "Appelez AdionTerminal.shared.initialize() d'abord.")
        }
        let fresh = try await provider.fetchConnection()
        connection = fresh
        return fresh
    }

    /// Tap to Pay rend un seul « lecteur » : cet iPhone.
    private func discoverPhone(simulated: Bool) async throws -> Reader {
        let config = try TapToPayDiscoveryConfigurationBuilder().setSimulated(simulated).build()
        return try await withCheckedThrowingContinuation { continuation in
            self.discovered = continuation
            self.discovery = Terminal.shared.discoverReaders(config, delegate: self) { [weak self] error in
                if let error, let pending = self?.discovered {
                    self?.discovered = nil
                    pending.resume(throwing: AdionTerminalError.from(error))
                }
            }
        }
    }
}

extension AdionTerminal: DiscoveryDelegate {
    public func terminal(_ terminal: Terminal, didUpdateDiscoveredReaders readers: [Reader]) {
        guard let phone = readers.first, let pending = discovered else { return }
        discovered = nil
        pending.resume(returning: phone)
    }
}

extension AdionTerminal: TapToPayReaderDelegate {
    public func tapToPayReader(_ reader: Reader, didStartInstallingUpdate update: ReaderSoftwareUpdate, cancelable: Cancelable?) {}
    public func tapToPayReader(_ reader: Reader, didReportReaderSoftwareUpdateProgress progress: Float) {}
    public func tapToPayReader(_ reader: Reader, didFinishInstallingUpdate update: ReaderSoftwareUpdate?, error: (any Error)?) {}
    public func tapToPayReader(_ reader: Reader, didRequestReaderInput inputOptions: ReaderInputOptions = []) {}
    public func tapToPayReader(_ reader: Reader, didRequestReaderDisplayMessage displayMessage: ReaderDisplayMessage) {}
    public func reader(_ reader: Reader, didDisconnect reason: DisconnectReason) {}
}

/// Le jeton de connexion, demandé à Adion par votre serveur à chaque fois qu'il faut : jamais gardé.
private final class TokenBridge: NSObject, ConnectionTokenProvider {
    weak var owner: AdionTerminal?

    init(owner: AdionTerminal) {
        self.owner = owner
    }

    func fetchConnectionToken(_ completion: @escaping ConnectionTokenCompletionBlock) {
        Task {
            do {
                guard let owner else { throw AdionTerminalError(code: .notInitialized, message: "Adion Terminal n'est pas prêt.") }
                completion(try await owner.fetchConnection().secret, nil)
            } catch {
                completion(nil, error)
            }
        }
    }
}
