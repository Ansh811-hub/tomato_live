export interface StoredSession {
  accessToken: string;
  expiresAtMs: number;
}

export interface TokenStorage {
  getSession(): StoredSession | null;
  getToken(): string | null;
  setSession(accessToken: string, expiresInSeconds: number): void;
  clear(): void;
  isExpired(nowMs?: number): boolean;
}

const SESSION_KEY = 'tomato_live.session';

/**
 * Isolated JWT storage abstraction.
 *
 * Security decision (existing backend contract):
 * Tomato Live's Spring Boot API returns a stateless HS256 JWT in the JSON body
 * of /api/auth/login and /api/auth/register. It does NOT currently issue HttpOnly
 * cookies or refresh tokens.
 *
 * Rather than persisting tokens in long-lived localStorage, this default adapter
 * keeps the token in memory first and mirrors it to sessionStorage so a page
 * refresh in the same tab keeps the user signed in while closing the tab clears
 * credentials. Still, any JS-readable storage is exposed to XSS, so strict CSP
 * headers and zero unsafe HTML injection are mandatory. Replace this adapter with
 * an in-memory-only or cookie-backed strategy if the backend later adds HttpOnly
 * cookie / refresh-token endpoints.
 */
export function createSessionTokenStorage(
  storage: Storage | null = typeof window !== 'undefined' ? window.sessionStorage : null,
): TokenStorage {
  let memorySession: StoredSession | null = null;

  const readPersisted = (): StoredSession | null => {
    if (!storage) {
      return null;
    }
    try {
      const raw = storage.getItem(SESSION_KEY);
      if (!raw) {
        return null;
      }
      const parsed: unknown = JSON.parse(raw);
      if (
        typeof parsed === 'object' &&
        parsed !== null &&
        'accessToken' in parsed &&
        'expiresAtMs' in parsed &&
        typeof (parsed as StoredSession).accessToken === 'string' &&
        typeof (parsed as StoredSession).expiresAtMs === 'number'
      ) {
        return parsed as StoredSession;
      }
      storage.removeItem(SESSION_KEY);
      return null;
    } catch {
      try {
        storage.removeItem(SESSION_KEY);
      } catch {
        // Ignore storage removal errors.
      }
      return null;
    }
  };

  const clear = (): void => {
    memorySession = null;
    try {
      storage?.removeItem(SESSION_KEY);
    } catch {
      // Ignore storage access errors in restricted browsing contexts.
    }
  };

  const getSession = (): StoredSession | null => {
    const session = memorySession ?? readPersisted();
    if (!session) {
      return null;
    }
    if (Date.now() >= session.expiresAtMs) {
      clear();
      return null;
    }
    memorySession = session;
    return session;
  };

  return {
    getSession,
    getToken(): string | null {
      return getSession()?.accessToken ?? null;
    },
    setSession(accessToken: string, expiresInSeconds: number): void {
      const safeTtlMs = Math.max(0, expiresInSeconds) * 1000;
      const session: StoredSession = {
        accessToken,
        expiresAtMs: Date.now() + safeTtlMs,
      };
      memorySession = session;
      try {
        storage?.setItem(SESSION_KEY, JSON.stringify(session));
      } catch {
        // Memory session remains active even if sessionStorage is unavailable.
      }
    },
    clear,
    isExpired(nowMs: number = Date.now()): boolean {
      const session = memorySession ?? readPersisted();
      if (!session) {
        return true;
      }
      return nowMs >= session.expiresAtMs;
    },
  };
}

export const defaultTokenStorage: TokenStorage = createSessionTokenStorage();
