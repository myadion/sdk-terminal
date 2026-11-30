import Foundation
import React

/// Le pont React Native d'Adion Terminal, côté iOS : chaque appel du JavaScript
/// passe à la bibliothèque AdionTerminal, et la connexion du poste est demandée
/// au JavaScript (qui la demande à votre serveur) à chaque fois qu'il le faut.
@objc(AdionTerminal)
final class AdionTerminalModule: RCTEventEmitter, AdionConnectionProvider {
    private static let fetchConnectionEvent = "AdionTerminalFetchConnection"
    private var pending: CheckedContinuation<AdionConnection, Error>?

    override static func requiresMainQueueSetup() -> Bool { false }

    override func supportedEvents() -> [String]! { [Self.fetchConnectionEvent] }

    func fetchConnection() async throws -> AdionConnection {
        try await withCheckedThrowingContinuation { continuation in
            self.pending = continuation
            self.sendEvent(withName: Self.fetchConnectionEvent, body: nil)
        }
    }

    @objc(initialize:rejecter:)
    func initialize(_ resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        AdionTerminal.shared.initialize(provider: self)
        resolve(nil)
    }

    @objc(setConnection:)
    func setConnection(_ json: String) {
        guard let pending else { return }
        self.pending = nil
        do {
            pending.resume(returning: try AdionConnection(json: Data(json.utf8)))
        } catch {
            pending.resume(throwing: error)
        }
    }

    @objc(failConnection:)
    func failConnection(_ message: String) {
        pending?.resume(throwing: AdionTerminalError(code: .connectionFailed, message: message))
        pending = nil
    }

    @objc(connectTapToPay:resolver:rejecter:)
    func connectTapToPay(_ simulated: Bool, resolver resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        Task {
            do {
                try await AdionTerminal.shared.connectTapToPay(simulated: simulated)
                resolve(nil)
            } catch let error as AdionTerminalError {
                reject(error.code.rawValue, error.message, error)
            } catch {
                reject("generic", error.localizedDescription, error)
            }
        }
    }

    @objc(collect:resolver:rejecter:)
    func collect(_ sdkClientSecret: String, resolver resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        Task {
            switch await AdionTerminal.shared.collect(sdkClientSecret: sdkClientSecret) {
            case .succeeded:
                resolve(["status": "succeeded"])
            case let .failed(code, canceled):
                resolve(["status": "failed", "code": code.rawValue, "canceled": canceled])
            }
        }
    }

    @objc func cancelCollect() {
        AdionTerminal.shared.cancelCollect()
    }

    @objc(disconnect:rejecter:)
    func disconnect(_ resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        Task {
            do {
                try await AdionTerminal.shared.disconnect()
                resolve(nil)
            } catch let error as AdionTerminalError {
                reject(error.code.rawValue, error.message, error)
            } catch {
                reject("generic", error.localizedDescription, error)
            }
        }
    }

    @objc(isConnected:rejecter:)
    func isConnected(_ resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        resolve(AdionTerminal.shared.isConnected)
    }
}
