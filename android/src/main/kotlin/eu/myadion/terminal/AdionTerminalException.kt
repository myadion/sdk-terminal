package eu.myadion.terminal

import com.stripe.stripeterminal.external.models.TerminalErrorCode
import com.stripe.stripeterminal.external.models.TerminalException

/**
 * Une erreur d'Adion Terminal, avec un code stable, le même sur Android, iOS
 * et React Native.
 */
class AdionTerminalException(val code: String, message: String, cause: Throwable? = null) : Exception(message, cause) {

    companion object {
        const val NOT_INITIALIZED = "not_initialized"
        const val NOT_CONNECTED = "not_connected"
        const val UNSUPPORTED_DEVICE = "unsupported_device"
        const val PERMISSIONS = "permissions"
        const val LOCATION_MISSING = "location_missing"
        const val CONNECTION_FAILED = "connection_failed"
        const val CANCELED = "canceled"
        const val DECLINED = "declined"
        const val NETWORK = "network"
        const val NOT_COMPLETED = "not_completed"
        const val GENERIC = "generic"

        /** Traduit une erreur du moteur de paiement en code Adion, sans jamais nommer le moteur. */
        internal fun from(e: TerminalException): AdionTerminalException {
            val name = e.errorCode.name
            val code = when {
                e.errorCode == TerminalErrorCode.CANCELED -> CANCELED
                name.contains("DECLINED") -> DECLINED
                name.contains("UNSUPPORTED") || name.contains("TAP_TO_PAY_DEVICE") || name.contains("NFC_DISABLED") -> UNSUPPORTED_DEVICE
                name.contains("PERMISSION") || name.contains("LOCATION_SERVICES") -> PERMISSIONS
                name.contains("NETWORK") || name.contains("REQUEST_TIMED_OUT") -> NETWORK
                name.contains("CONNECT") || name.contains("READER") -> CONNECTION_FAILED
                else -> GENERIC
            }
            return AdionTerminalException(code, message(code), e)
        }

        private fun message(code: String): String = when (code) {
            CANCELED -> "Paiement annulé."
            DECLINED -> "Carte refusée."
            UNSUPPORTED_DEVICE -> "Ce téléphone n'encaisse pas avec Tap to Pay."
            PERMISSIONS -> "Autorisations manquantes (localisation, NFC)."
            NETWORK -> "Réseau indisponible."
            CONNECTION_FAILED -> "Le téléphone n'a pas pu se préparer à encaisser."
            else -> "Le paiement n'a pas abouti."
        }
    }
}
