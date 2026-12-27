import { describe, expect, it, vi } from 'vitest';
import { ApiError, createApiClient, parseBackendError } from '../api/client';
import { createSessionTokenStorage } from '../auth/tokenStorage';

describe('API error parsing and client', () => {
  it('parses 400 validation error format with messages map', () => {
    const err = parseBackendError(400, 'Bad Request', {
      timestamp: '2026-12-27T12:00:00Z',
      status: 400,
      error: 'Validation Failed',
      messages: {
        email: 'Email must be valid',
        password: 'Password must be between 8 and 72 characters',
      },
    });

    expect(err).toBeInstanceOf(ApiError);
    expect(err.status).toBe(400);
    expect(err.error).toBe('Validation Failed');
    expect(err.fieldErrors).toEqual({
      email: 'Email must be valid',
      password: 'Password must be between 8 and 72 characters',
    });
    expect(err.message).toContain('Email must be valid');
  });

  it('parses standard backend error format across 401/403/409/422/503', () => {
    for (const status of [401, 403, 409, 422, 503]) {
      const err = parseBackendError(status, 'Error', {
        timestamp: '2026-12-27T12:00:00Z',
        status,
        error: `Status ${status}`,
        message: `Backend message ${status}`,
      });
      expect(err.status).toBe(status);
      expect(err.message).toBe(`Backend message ${status}`);
      expect(err.fieldErrors).toEqual({});
    }
  });

  it('attaches Bearer token, Idempotency-Key, and triggers onUnauthorized on 401', async () => {
    const storage = createSessionTokenStorage(null);
    storage.setSession('jwt-abc', 3600);
    const onUnauthorized = vi.fn();

    const fetchMock = vi.fn<typeof fetch>().mockResolvedValueOnce(
      new Response(
        JSON.stringify({ status: 401, error: 'Unauthorized', message: 'Token expired' }),
        { status: 401, headers: { 'Content-Type': 'application/json' } },
      ),
    );

    const client = createApiClient({
      tokenStorage: storage,
      onUnauthorized,
      fetchImpl: fetchMock,
    });

    const controller = new AbortController();
    await expect(
      client('/api/orders', {
        method: 'POST',
        body: { total: 100 },
        idempotencyKey: 'idem-1',
        signal: controller.signal,
      }),
    ).rejects.toMatchObject({ status: 401, message: 'Token expired' });

    const [, init] = fetchMock.mock.calls[0]!;
    const headers = init?.headers as Record<string, string>;
    expect(headers.Authorization).toBe('Bearer jwt-abc');
    expect(headers['Idempotency-Key']).toBe('idem-1');
    expect(headers['Content-Type']).toBe('application/json');
    expect(init?.signal).toBe(controller.signal);
    expect(onUnauthorized).toHaveBeenCalledTimes(1);
  });
});
