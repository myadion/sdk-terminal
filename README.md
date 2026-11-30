# Adion Terminal

Encaisser en présentiel avec **Adion Pay**, depuis votre application : le téléphone devient un terminal de paiement (Tap to Pay).

| Plateforme | Paquet | Dossier |
| --- | --- | --- |
| React Native | `@myadion/terminal` sur npm | [`react-native/`](react-native) |
| Android (Kotlin) | `com.github.myadion:sdk-terminal` sur JitPack | [`android/`](android) |
| iOS (Swift) | paquet Swift `AdionTerminal` | [`ios/`](ios) |

Le guide complet : **[docs.myadion.com/api/tap-to-pay](https://docs.myadion.com/api/tap-to-pay)**. Chaque route de l'API est décrite sur [adion-api.eu](https://adion-api.eu), groupe **Pay**.

## Le principe

Le paiement est toujours créé par **votre serveur** : une session Adion Pay en `ui_mode: terminal`, avec le poste de caisse. L'application ne fait que le présenter à la carte de l'acheteur, avec le secret de la session (`sdk_client_secret`). Aucune clé de paiement ne vit dans le téléphone.

```ts
import AdionTerminal from '@myadion/terminal';

// Une fois, au lancement : votre serveur demande la connexion du poste à Adion.
await AdionTerminal.initialize(() => monServeur.connexionDuPoste());

// Préparer le téléphone.
await AdionTerminal.connectTapToPay();

// Encaisser : votre serveur crée la session et rend son sdk_client_secret.
const session = await monServeur.creerUnPaiement(1980);
const result = await AdionTerminal.collect(session.sdk_client_secret);
```

Le résultat fait foi sur votre serveur par le webhook `payment.succeeded`.

## Les mêmes fonctions partout

| Fonction | Ce qu'elle fait |
| --- | --- |
| `initialize(fournisseur)` | Une fois, au lancement. Le fournisseur demande à votre serveur la connexion du poste (`POST /v1/pay/terminal/connection-token`), à chaque fois qu'il le faut. |
| `connectTapToPay(simulated)` | Prépare le téléphone. `simulated` : en mode essai seulement. |
| `collect(sdkClientSecret)` | Présente le paiement à la carte, puis le confirme. Rend `succeeded`, ou `failed` avec un code. |
| `cancelCollect()` | L'acheteur renonce : `collect` rend `canceled`. |
| `disconnect()` | Déconnecte le téléphone. |
| `isConnected` | Le téléphone est-il prêt ? |

Codes d'erreur : `not_initialized`, `not_connected`, `unsupported_device`, `permissions`, `location_missing`, `connection_failed`, `canceled`, `declined`, `network`, `not_completed`, `generic`.

## Ce qu'il faut au téléphone

- **Android** : 8.0 (API 26) ou plus, NFC, non rooté, localisation autorisée. Dans `Application.onCreate`, ne faites rien quand `AdionTerminal.isInTapToPayProcess()` répond vrai : Tap to Pay tourne dans un second processus de votre application.
- **iPhone** : iOS 16.4 ou plus, un iPhone XS ou plus récent. Apple exige que l'éditeur de l'application obtienne l'autorisation « Tap to Pay on iPhone » (entitlement `com.apple.developer.proximity-reader.payment.acceptance`) : c'est à vous de la demander à Apple pour votre application.

## Développer

- Android : `cd android && ./gradlew assembleRelease`.
- React Native : `cd react-native && npm install && npm run typecheck`. `npm pack` copie les cœurs Android et iOS dans le paquet (`scripts/sync-core.mjs`).
- iOS : `swift build` à la racine, sur un Mac avec Xcode (le `Package.swift` est à la racine pour le gestionnaire de paquets Swift).

## Licence

MIT. Le moteur de paiement embarqué suit sa propre licence.
