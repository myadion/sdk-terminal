package eu.myadion.terminal.reactnative

import android.app.Application
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.modules.core.DeviceEventManagerModule
import eu.myadion.terminal.AdionConnection
import eu.myadion.terminal.AdionConnectionProvider
import eu.myadion.terminal.AdionPaymentResult
import eu.myadion.terminal.AdionTerminal
import eu.myadion.terminal.AdionTerminalException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Le pont React Native d'Adion Terminal : chaque appel du JavaScript passe à
 * la bibliothèque Android, et la connexion du poste est demandée au
 * JavaScript (qui la demande à votre serveur) à chaque fois qu'il le faut.
 */
class AdionTerminalModule(private val context: ReactApplicationContext) : ReactContextBaseJavaModule(context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    @Volatile
    private var pending: CompletableDeferred<AdionConnection>? = null

    override fun getName(): String = "AdionTerminal"

    @ReactMethod
    fun initialize(promise: Promise) {
        try {
            AdionTerminal.initialize(context.applicationContext as Application, object : AdionConnectionProvider {
                override suspend fun fetchConnection(): AdionConnection {
                    val deferred = CompletableDeferred<AdionConnection>()
                    pending = deferred
                    context.getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
                        .emit(FETCH_CONNECTION, null)
                    return deferred.await()
                }
            })
            promise.resolve(null)
        } catch (e: Throwable) {
            reject(promise, e)
        }
    }

    @ReactMethod
    fun setConnection(json: String) {
        val deferred = pending ?: return
        pending = null
        try {
            deferred.complete(AdionConnection.fromJson(json))
        } catch (e: Throwable) {
            deferred.completeExceptionally(e)
        }
    }

    @ReactMethod
    fun failConnection(message: String) {
        pending?.completeExceptionally(AdionTerminalException(AdionTerminalException.CONNECTION_FAILED, message))
        pending = null
    }

    @ReactMethod
    fun connectTapToPay(simulated: Boolean, promise: Promise) {
        scope.launch {
            try {
                AdionTerminal.connectTapToPay(simulated)
                promise.resolve(null)
            } catch (e: Throwable) {
                reject(promise, e)
            }
        }
    }

    @ReactMethod
    fun collect(sdkClientSecret: String, promise: Promise) {
        scope.launch {
            val out = Arguments.createMap()
            when (val result = AdionTerminal.collect(sdkClientSecret)) {
                is AdionPaymentResult.Succeeded -> out.putString("status", "succeeded")
                is AdionPaymentResult.Failed -> {
                    out.putString("status", "failed")
                    out.putString("code", result.code)
                    out.putBoolean("canceled", result.canceled)
                }
            }
            promise.resolve(out)
        }
    }

    @ReactMethod
    fun cancelCollect() = AdionTerminal.cancelCollect()

    @ReactMethod
    fun disconnect(promise: Promise) {
        scope.launch {
            try {
                AdionTerminal.disconnect()
                promise.resolve(null)
            } catch (e: Throwable) {
                reject(promise, e)
            }
        }
    }

    @ReactMethod
    fun isConnected(promise: Promise) = promise.resolve(AdionTerminal.isConnected)

    // Exigés par NativeEventEmitter.
    @ReactMethod
    fun addListener(eventName: String) = Unit

    @ReactMethod
    fun removeListeners(count: Int) = Unit

    private fun reject(promise: Promise, e: Throwable) {
        val code = (e as? AdionTerminalException)?.code ?: AdionTerminalException.GENERIC
        promise.reject(code, e.message ?: "Le paiement n'a pas abouti.")
    }

    companion object {
        const val FETCH_CONNECTION = "AdionTerminalFetchConnection"
    }
}
