import type { StandardErrorPayload, ValidationErrorPayload } from './types';
import { buildApiUrl } from '../utils/env';
import { defaultTokenStorage, type TokenStorage } from '../auth/tokenStorage';

export class ApiError extends Error {
  readonly status: number;
  readonly error: string;
  readonly fieldErrors: Record<string, string>;
  readonly timestamp?: string;

  constructor(options: {
    status: number;
    error: string;
    message: string;
    fieldErrors?: Record<string, string>;
    timestamp?: string;
  }) {
    super(options.message);
    this.name = 'ApiError';
    this.status = options.status;
    this.error = options.error;
    this.fieldErrors = options.fieldErrors ?? {};
    this.timestamp = options.timestamp;
  }
}

export interface ApiRequestOptions {
  method?: 'GET' | 'POST' | 'PUT' | 'PATCH' | 'DELETE';
  body?: unknown;
  headers?: Record<string, string>;
  signal?: AbortSignal;
  auth?: boolean;
  idempotencyKey?: string;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}

/**
 * Parses both Tomato Live backend error shapes:
 * 1. MethodArgumentNotValidException (400): { timestamp, status, error, messages: { field: msg } }
 * 2. Standard errors (400/401/403/404/409/429/503): { timestamp, status, error, message }
 */
export function parseBackendError(
  status: number,
  fallbackStatusText: string,
  payload: unknown,
): ApiError {
  if (isRecord(payload)) {
    const errorLabel =
      typeof payload.error === 'string' && payload.error.trim().length > 0
        ? payload.error
        : fallbackStatusText || statusLabel(status);
    const timestamp = typeof payload.timestamp === 'string' ? payload.timestamp : undefined;

    if (isRecord(payload.messages)) {
      const validationPayload = payload as unknown as ValidationErrorPayload;
      const fieldErrors: Record<string, string> = {};
      for (const [key, val] of Object.entries(validationPayload.messages)) {
        if (typeof val === 'string') {
          fieldErrors[key] = val;
        }
      }
      const combined = Object.values(fieldErrors).join('; ');
      return new ApiError({
        status,
        error: errorLabel,
        message: combined || defaultMessageForStatus(status),
        fieldErrors,
        timestamp,
      });
    }

    const stdPayload = payload as unknown as StandardErrorPayload;
    const message =
      typeof stdPayload.message === 'string' && stdPayload.message.trim().length > 0
        ? stdPayload.message
        : defaultMessageForStatus(status);

    return new ApiError({
      status,
      error: errorLabel,
      message,
      timestamp,
    });
  }

  return new ApiError({
    status,
    error: fallbackStatusText || statusLabel(status),
    message: defaultMessageForStatus(status),
  });
}

function statusLabel(status: number): string {
  switch (status) {
    case 401:
      return 'Unauthorized';
    case 403:
      return 'Forbidden';
    case 404:
      return 'Not Found';
    case 409:
      return 'Conflict';
    case 422:
      return 'Unprocessable Entity';
    case 429:
      return 'Too Many Requests';
    case 503:
      return 'Service Unavailable';
    default:
      return 'Request Error';
  }
}

function defaultMessageForStatus(status: number): string {
  switch (status) {
    case 401:
      return 'Authentication required or session has expired.';
    case 403:
      return 'You do not have permission to perform this action.';
    case 404:
      return 'The requested resource was not found.';
    case 409:
      return 'The request conflicted with the current state. Please refresh and retry.';
    case 422:
      return 'The submitted data could not be processed.';
    case 429:
      return 'Too many requests. Please wait a moment and try again.';
    case 503:
      return 'Service is temporarily unavailable. Please retry shortly.';
    default:
      return 'An unexpected error occurred. Please try again.';
  }
}

export interface ApiClientConfig {
  tokenStorage?: TokenStorage;
  onUnauthorized?: () => void;
  fetchImpl?: typeof fetch;
}

export function createApiClient(config: ApiClientConfig = {}) {
  const tokenStorage = config.tokenStorage ?? defaultTokenStorage;

  return async function apiRequest<T>(
    path: string,
    options: ApiRequestOptions = {},
  ): Promise<T> {
    const {
      method = 'GET',
      body,
      headers: extraHeaders = {},
      signal,
      auth = true,
      idempotencyKey,
    } = options;

    const headers: Record<string, string> = {
      Accept: 'application/json',
      ...extraHeaders,
    };

    if (body !== undefined) {
      headers['Content-Type'] = 'application/json';
    }

    if (idempotencyKey) {
      headers['Idempotency-Key'] = idempotencyKey;
    }

    if (auth) {
      const token = tokenStorage.getToken();
      if (token) {
        headers.Authorization = `Bearer ${token}`;
      }
    }

    const activeFetch = config.fetchImpl ?? globalThis.fetch;
    const response = await activeFetch(buildApiUrl(path), {
      method,
      headers,
      body: body !== undefined ? JSON.stringify(body) : undefined,
      signal,
    });

    if (!response.ok) {
      let payload: unknown = null;
      const contentType = response.headers.get('content-type') ?? '';
      if (contentType.includes('application/json')) {
        try {
          payload = await response.json();
        } catch {
          payload = null;
        }
      }
      const apiError = parseBackendError(response.status, response.statusText, payload);
      if (response.status === 401 && auth) {
        config.onUnauthorized?.();
      }
      throw apiError;
    }

    if (response.status === 204) {
      return undefined as T;
    }

    const contentType = response.headers.get('content-type') ?? '';
    if (!contentType.includes('application/json')) {
      return (await response.text()) as unknown as T;
    }

    return (await response.json()) as T;
  };
}

let unauthorizedListener: (() => void) | null = null;

export function setGlobalUnauthorizedHandler(handler: (() => void) | null): void {
  unauthorizedListener = handler;
}

export const apiClient = createApiClient({
  tokenStorage: defaultTokenStorage,
  onUnauthorized: () => unauthorizedListener?.(),
});
