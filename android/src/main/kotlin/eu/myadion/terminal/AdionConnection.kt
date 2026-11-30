package eu.myadion.terminal

import org.json.JSONObject

/**
 * La connexion d'un poste de caisse, telle qu'Adion la donne à votre serveur
 * (`POST /v1/pay/terminal/connection-token`). Passez la réponse telle quelle :
 * [fromJson] la lit.
 *
 * @property secret le jeton de connexion, à usage court : jamais gardé.
 * @property readerLocationId le lieu de vente du poste, pour le moteur de paiement.
 * @property onBehalfOf le compte du marchand.
 * @property merchantDisplayName le nom affiché par l'écran Tap to Pay.
 */
data class AdionConnection(
    val secret: String,
    val readerLocationId: String,
    val onBehalfOf: String? = null,
    val merchantDisplayName: String? = null,
) {
    companion object {
        /** La réponse de `POST /v1/pay/terminal/connection-token`, telle quelle. */
        @JvmStatic
        fun fromJson(json: String): AdionConnection {
            val body = JSONObject(json)
            return AdionConnection(
                secret = body.getString("secret"),
                readerLocationId = body.optString("reader_location_id"),
                onBehalfOf = body.optString("on_behalf_of").ifBlank { null },
                merchantDisplayName = body.optString("merchant_display_name").ifBlank { null },
            )
        }
    }
}

/**
 * Demande à votre serveur la connexion du poste. Votre serveur appelle
 * `POST /v1/pay/terminal/connection-token` avec le jeton de son application
 * Adion : le secret de l'application ne vit jamais dans le téléphone.
 */
interface AdionConnectionProvider {
    suspend fun fetchConnection(): AdionConnection
}

/** Le résultat d'un encaissement. */
sealed class AdionPaymentResult {
    /** La carte est débitée. Le webhook `payment.succeeded` le confirme à votre serveur. */
    data object Succeeded : AdionPaymentResult()

    /** Rien n'est débité : carte refusée, annulé par l'acheteur ([canceled]), réseau… */
    data class Failed(val code: String, val canceled: Boolean) : AdionPaymentResult()
}
