package eu.myadion.terminal

import android.app.Application
import com.stripe.stripeterminal.Terminal
import com.stripe.stripeterminal.TerminalApplicationDelegate
import com.stripe.stripeterminal.external.callable.Callback
import com.stripe.stripeterminal.external.callable.Cancelable
import com.stripe.stripeterminal.external.callable.ConnectionTokenCallback
import com.stripe.stripeterminal.external.callable.ConnectionTokenProvider
import com.stripe.stripeterminal.external.callable.DiscoveryListener
import com.stripe.stripeterminal.external.callable.PaymentIntentCallback
import com.stripe.stripeterminal.external.callable.ReaderCallback
import com.stripe.stripeterminal.external.callable.TapToPayReaderListener
import com.stripe.stripeterminal.external.callable.TerminalListener
import com.stripe.stripeterminal.external.models.CollectPaymentIntentConfiguration
import com.stripe.stripeterminal.external.models.ConfirmPaymentIntentConfiguration
import com.stripe.stripeterminal.external.models.ConnectionConfiguration
import com.stripe.stripeterminal.external.models.ConnectionStatus
import com.stripe.stripeterminal.external.models.ConnectionTokenException
import com.stripe.stripeterminal.external.models.DiscoveryConfiguration
import com.stripe.stripeterminal.external.models.PaymentIntent
import com.stripe.stripeterminal.external.models.Reader
import com.stripe.stripeterminal.external.models.TerminalException
import com.stripe.stripeterminal.log.LogLevel
import com.stripe.stripeterminal.taptopay.TapToPay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Adion Terminal : encaisser en présentiel sur un compte Adion Pay.
 *
 * Le paiement est toujours créé par votre serveur (une session Adion Pay en
 * `ui_mode: terminal`, avec le poste de caisse) : l'application ne fait que
 * le présenter à la carte de l'acheteur, avec le secret de la session
 * (`sdk_client_secret`). Aucune clé de paiement ne vit dans l'application.
 *
 * ```kotlin
 * AdionTerminal.initialize(application, connectionProvider)
 * AdionTerminal.connectTapToPay()
 * AdionTerminal.collect(session.sdkClientSecret)
 * ```
 */
object AdionTerminal {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /** La dernière connexion donnée par Adion : le lieu de vente et le marchand du poste. */
    @Volatile
    private var connection: AdionConnection? = null

    private var provider: AdionConnectionProvider? = null

    private var collecting: Cancelable? = null

    /**
     * Tap to Pay tourne dans un second processus de votre application, pour
     * protéger les données de la carte. Dans `Application.onCreate`, ne faites
     * rien d'autre quand cette fonction répond vrai.
     */
    @JvmStatic
    fun isInTapToPayProcess(): Boolean = TapToPay.isInTapToPayProcess()

    /**
     * À appeler une fois, dans `Application.onCreate` (hors du processus Tap to Pay).
     *
     * @param provider demande à votre serveur la connexion du poste
     *   (`POST /v1/pay/terminal/connection-token`), à chaque fois qu'il le faut.
     */
    @JvmStatic
    fun initialize(application: Application, provider: AdionConnectionProvider) {
        this.provider = provider
        TerminalApplicationDelegate.onCreate(application)
        if (Terminal.isInitialized()) {
            return
        }
        Terminal.init(
            application.applicationContext,
            LogLevel.NONE,
            TokenBridge(),
            object : TerminalListener {},
            null,
        )
    }

    /** Le téléphone est-il connecté et prêt à encaisser ? */
    @JvmStatic
    val isConnected: Boolean
        get() = Terminal.isInitialized() && Terminal.getInstance().connectionStatus == ConnectionStatus.CONNECTED

    /**
     * Prépare ce téléphone à encaisser avec Tap to Pay.
     *
     * @param simulated en mode essai seulement : un lecteur simulé, sans carte.
     * @throws AdionTerminalException `unsupported_device`, `not_initialized`,
     *   `connection_failed`, `location_missing`…
     */
    suspend fun connectTapToPay(simulated: Boolean = false) {
        requireInitialized()
        val terminal = Terminal.getInstance()
        if (isConnected) {
            return
        }
        val reader = discoverPhone(terminal, simulated)
        val location = (connection ?: fetchConnection()).readerLocationId
        if (location.isBlank()) {
            throw AdionTerminalException(AdionTerminalException.LOCATION_MISSING, "Le poste n'a pas de lieu de vente.")
        }
        val config = ConnectionConfiguration.TapToPayConnectionConfiguration(
            locationId = location,
            autoReconnectOnUnexpectedDisconnect = true,
            tapToPayReaderListener = object : TapToPayReaderListener {},
        )
        suspendCancellableCoroutine { continuation ->
            terminal.connectReader(reader, config, object : ReaderCallback {
                override fun onSuccess(reader: Reader) = continuation.resume(Unit)
                override fun onFailure(e: TerminalException) = continuation.resumeWithException(AdionTerminalException.from(e))
            })
        }
    }

    /**
     * Présente le paiement à la carte de l'acheteur, puis le confirme.
     *
     * @param sdkClientSecret le `sdk_client_secret` de la session créée par votre serveur.
     * @return `AdionPaymentResult.Succeeded` ou `AdionPaymentResult.Failed` (carte refusée, annulé…).
     */
    suspend fun collect(sdkClientSecret: String): AdionPaymentResult {
        requireInitialized()
        if (!isConnected) {
            return AdionPaymentResult.Failed(AdionTerminalException.NOT_CONNECTED, canceled = false)
        }
        val terminal = Terminal.getInstance()
        return try {
            val intent = suspendCancellableCoroutine { continuation ->
                terminal.retrievePaymentIntent(sdkClientSecret, intentCallback(continuation))
            }
            val processed = suspendCancellableCoroutine { continuation ->
                collecting = terminal.processPaymentIntent(
                    intent = intent,
                    collectConfig = CollectPaymentIntentConfiguration.Builder().build(),
                    confirmConfig = ConfirmPaymentIntentConfiguration.Builder().build(),
                    callback = intentCallback(continuation),
                )
            }
            if (processed.status == com.stripe.stripeterminal.external.models.PaymentIntentStatus.SUCCEEDED ||
                processed.status == com.stripe.stripeterminal.external.models.PaymentIntentStatus.REQUIRES_CAPTURE
            ) {
                AdionPaymentResult.Succeeded
            } else {
                AdionPaymentResult.Failed(AdionTerminalException.NOT_COMPLETED, canceled = false)
            }
        } catch (e: AdionTerminalException) {
            AdionPaymentResult.Failed(e.code, canceled = e.code == AdionTerminalException.CANCELED)
        } finally {
            collecting = null
        }
    }

    /** Interrompt la présentation en cours (l'acheteur renonce) : `collect` rend `canceled`. */
    fun cancelCollect() {
        collecting?.cancel(object : Callback {
            override fun onSuccess() = Unit
            override fun onFailure(e: TerminalException) = Unit
        })
    }

    /** Déconnecte le téléphone. */
    suspend fun disconnect() {
        if (!Terminal.isInitialized() || Terminal.getInstance().connectedReader == null) {
            return
        }
        suspendCancellableCoroutine { continuation ->
            Terminal.getInstance().disconnectReader(object : Callback {
                override fun onSuccess() = continuation.resume(Unit)
                override fun onFailure(e: TerminalException) = continuation.resumeWithException(AdionTerminalException.from(e))
            })
        }
    }

    // ------------------------------------------------------------------ interne

    private fun requireInitialized() {
        if (provider == null || !Terminal.isInitialized()) {
            throw AdionTerminalException(AdionTerminalException.NOT_INITIALIZED, "Appelez AdionTerminal.initialize() d'abord.")
        }
    }

    /** Tap to Pay rend un seul « lecteur » : ce téléphone. On l'attend au plus 15 secondes. */
    private suspend fun discoverPhone(terminal: Terminal, simulated: Boolean): Reader {
        var found: Reader? = null
        var failure: TerminalException? = null
        var discovery: Cancelable? = null
        val reader = withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine { continuation ->
                discovery = terminal.discoverReaders(
                    DiscoveryConfiguration.TapToPayDiscoveryConfiguration(isSimulated = simulated),
                    object : DiscoveryListener {
                        override fun onUpdateDiscoveredReaders(readers: List<Reader>) {
                            val phone = readers.firstOrNull() ?: return
                            if (found == null && continuation.isActive) {
                                found = phone
                                continuation.resume(phone)
                            }
                        }
                    },
                    object : Callback {
                        override fun onSuccess() = Unit
                        override fun onFailure(e: TerminalException) {
                            failure = e
                            if (continuation.isActive) {
                                continuation.resumeWithException(AdionTerminalException.from(e))
                            }
                        }
                    },
                )
            }
        }
        discovery?.takeIf { !it.isCompleted }?.cancel(object : Callback {
            override fun onSuccess() = Unit
            override fun onFailure(e: TerminalException) = Unit
        })
        return reader ?: throw failure?.let { AdionTerminalException.from(it) }
            ?: AdionTerminalException(AdionTerminalException.UNSUPPORTED_DEVICE, "Ce téléphone n'encaisse pas avec Tap to Pay.")
    }

    private fun intentCallback(continuation: kotlinx.coroutines.CancellableContinuation<PaymentIntent>) = object : PaymentIntentCallback {
        override fun onSuccess(paymentIntent: PaymentIntent) = continuation.resume(paymentIntent)
        override fun onFailure(e: TerminalException) = continuation.resumeWithException(AdionTerminalException.from(e))
    }

    private suspend fun fetchConnection(): AdionConnection {
        val current = provider ?: throw AdionTerminalException(AdionTerminalException.NOT_INITIALIZED, "Appelez AdionTerminal.initialize() d'abord.")
        return current.fetchConnection().also { connection = it }
    }

    /** Le jeton de connexion, demandé à Adion par votre serveur à chaque fois qu'il faut : jamais gardé. */
    private class TokenBridge : ConnectionTokenProvider {
        override fun fetchConnectionToken(callback: ConnectionTokenCallback) {
            scope.launch {
                try {
                    callback.onSuccess(fetchConnection().secret)
                } catch (e: Throwable) {
                    callback.onFailure(ConnectionTokenException("Adion n'a pas donné la connexion du poste.", e))
                }
            }
        }
    }
}
