import { describe, expect, it, vi } from 'vitest';
import { createSessionTokenStorage } from '../auth/tokenStorage';

function createMemoryStorage(): Storage {
  const map = new Map<string, string>();
  return {
    get length() {
      return map.size;
    },
    clear() {
      map.clear();
    },
    getItem(key: string) {
      return map.get(key) ?? null;
    },
    key(index: number) {
      return Array.from(map.keys())[index] ?? null;
    },
    removeItem(key: string) {
      map.delete(key);
    },
    setItem(key: string, value: string) {
      map.set(key, value);
    },
  };
}

describe('JWT session token storage abstraction', () => {
  it('stores, reads, and clears session tokens', () => {
    const backing = createMemoryStorage();
    const store = createSessionTokenStorage(backing);

    expect(store.getToken()).toBeNull();
    store.setSession('token-123', 3600);
    expect(store.getToken()).toBe('token-123');
    expect(store.isExpired()).toBe(false);

    store.clear();
    expect(store.getToken()).toBeNull();
    expect(store.isExpired()).toBe(true);
  });

  it('evicts expired tokens automatically', () => {
    vi.useFakeTimers();
    try {
      const store = createSessionTokenStorage(createMemoryStorage());
      store.setSession('short-lived', 10);
      expect(store.getToken()).toBe('short-lived');

      vi.advanceTimersByTime(11_000);
      expect(store.getToken()).toBeNull();
      expect(store.isExpired()).toBe(true);
    } finally {
      vi.useRealTimers();
    }
  });

  it('discards corrupted persisted payloads safely', () => {
    const backing = createMemoryStorage();
    backing.setItem('tomato_live.session', '{not-json');
    const store = createSessionTokenStorage(backing);

    expect(store.getToken()).toBeNull();
    expect(backing.getItem('tomato_live.session')).toBeNull();
  });
});
