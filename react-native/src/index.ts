import { NativeEventEmitter, NativeModules, PermissionsAndroid, Platform } from 'react-native';

/**
 * Adion Terminal : encaisser en présentiel (Tap to Pay) sur un compte Adion Pay.
 *
 * Le paiement est toujours créé par votre serveur (une session Adion Pay en
 * `ui_mode: terminal`, avec le poste de caisse) : l'application ne fait que le
 * présenter à la carte de l'acheteur, avec le secret de la session
 * (`sdk_client_secret`). Aucune clé de paiement ne vit dans l'application.
 */

/** La réponse de `POST /v1/pay/terminal/connection-token`, telle que votre serveur la reçoit d'Adion. */
export type AdionConnection = {
  secret: string;
  reader_location_id: string;
  on_behalf_of?: string | null;
  merchant_display_name?: string | null;
  [key: string]: unknown;
};

/** Les codes d'erreur, les mêmes sur Android, iOS et React Native. */
export type AdionTerminalErrorCode =
  | 'not_initialized'
  | 'not_connected'
  | 'unsupported_device'
  | 'permissions'
  | 'location_missing'
  | 'connection_failed'
  | 'canceled'
  | 'declined'
  | 'network'
  | 'not_completed'
  | 'generic';

export type AdionPaymentResult =
  | { status: 'succeeded' }
  | { status: 'failed'; code: AdionTerminalErrorCode; canceled: boolean };

export class AdionTerminalError extends Error {
  constructor(
    public readonly code: AdionTerminalErrorCode,
    message: string,
  ) {
    super(message);
    this.name = 'AdionTerminalError';
  }
}

type NativeModule = {
  initialize(): Promise<void>;
  setConnection(json: string): void;
  failConnection(message: string): void;
  connectTapToPay(simulated: boolean): Promise<void>;
  collect(sdkClientSecret: string): Promise<{ status: string; code?: string; canceled?: boolean }>;
  cancelCollect(): void;
  disconnect(): Promise<void>;
  isConnected(): Promise<boolean>;
  addListener(event: string): void;
  removeListeners(count: number): void;
};

const LINKING_ERROR =
  "@myadion/terminal n'est pas lié à l'application : reconstruisez-la (npx expo prebuild, ou pod install puis une nouvelle construction).";

const native: NativeModule =
  (NativeModules.AdionTerminal as NativeModule | undefined) ??
  (new Proxy(
    {},
    {
      get() {
        throw new AdionTerminalError('not_initialized', LINKING_ERROR);
      },
    },
  ) as NativeModule);

const FETCH_CONNECTION = 'AdionTerminalFetchConnection';

let subscription: { remove(): void } | null = null;

function toError(error: unknown): AdionTerminalError {
  if (error instanceof AdionTerminalError) return error;
  const e = error as { code?: string; message?: string };
  return new AdionTerminalError((e?.code as AdionTerminalErrorCode) || 'generic', e?.message || 'Le paiement n’a pas abouti.');
}

export const AdionTerminal = {
  /**
   * À appeler une fois, au lancement.
   *
   * @param fetchConnection demande à votre serveur la connexion du poste ;
   *   votre serveur appelle `POST /v1/pay/terminal/connection-token` avec le
   *   jeton de son application Adion et rend la réponse telle quelle.
   */
  async initialize(fetchConnection: () => Promise<AdionConnection>): Promise<void> {
    subscription?.remove();
    subscription = new NativeEventEmitter(NativeModules.AdionTerminal).addListener(FETCH_CONNECTION, async () => {
      try {
        native.setConnection(JSON.stringify(await fetchConnection()));
      } catch (error) {
        native.failConnection(String((error as Error)?.message ?? error));
      }
    });
    if (Platform.OS === 'android') {
      // Tap to Pay demande la localisation, pour situer le paiement.
      const granted = await PermissionsAndroid.request(PermissionsAndroid.PERMISSIONS.ACCESS_FINE_LOCATION);
      if (granted !== PermissionsAndroid.RESULTS.GRANTED) {
        throw new AdionTerminalError('permissions', 'Autorisez la localisation pour encaisser.');
      }
    }
    await native.initialize().catch((e) => Promise.reject(toError(e)));
  },

  /** Prépare ce téléphone à encaisser avec Tap to Pay. `simulated` : en mode essai seulement. */
  async connectTapToPay(options: { simulated?: boolean } = {}): Promise<void> {
    await native.connectTapToPay(Boolean(options.simulated)).catch((e) => Promise.reject(toError(e)));
  },

  /** Présente le paiement à la carte de l'acheteur, puis le confirme. */
  async collect(sdkClientSecret: string): Promise<AdionPaymentResult> {
    const result = await native.collect(sdkClientSecret).catch((e) => {
      const error = toError(e);
      return { status: 'failed', code: error.code, canceled: error.code === 'canceled' };
    });
    if (result.status === 'succeeded') return { status: 'succeeded' };
    return { status: 'failed', code: (result.code as AdionTerminalErrorCode) || 'generic', canceled: Boolean(result.canceled) };
  },

  /** Interrompt la présentation en cours : `collect` rend `canceled`. */
  cancelCollect(): void {
    native.cancelCollect();
  },

  /** Déconnecte le téléphone. */
  async disconnect(): Promise<void> {
    await native.disconnect().catch((e) => Promise.reject(toError(e)));
  },

  /** Le téléphone est-il connecté et prêt à encaisser ? */
  isConnected(): Promise<boolean> {
    return native.isConnected();
  },
};

export default AdionTerminal;
