import { apiClient, parseBackendError } from '../api/client';
import type {
  HeartbeatEvent,
  OrderTrackingSnapshot,
  TrackingEvent,
} from '../api/types';
import { buildApiUrl } from '../utils/env';
import { defaultTokenStorage, type TokenStorage } from '../auth/tokenStorage';

export interface ParsedSseMessage {
  id?: string;
  event: string;
  data: string;
}

/**
 * Incremental SSE stream parser that correctly handles arbitrary TCP chunk boundaries,
 * multi-line `data:` fields, CRLF/LF line endings, and comment lines (`:`).
 */
export class SseChunkParser {
  private buffer = '';

  feed(chunk: string): ParsedSseMessage[] {
    this.buffer += chunk.replace(/\r\n/g, '\n').replace(/\r/g, '\n');
    const messages: ParsedSseMessage[] = [];

    let boundaryIndex = this.buffer.indexOf('\n\n');
    while (boundaryIndex !== -1) {
      const rawBlock = this.buffer.slice(0, boundaryIndex);
      this.buffer = this.buffer.slice(boundaryIndex + 2);
      const parsed = parseEventBlock(rawBlock);
      if (parsed) {
        messages.push(parsed);
      }
      boundaryIndex = this.buffer.indexOf('\n\n');
    }

    return messages;
  }

  flush(): ParsedSseMessage[] {
    if (!this.buffer.trim()) {
      this.buffer = '';
      return [];
    }
    const parsed = parseEventBlock(this.buffer);
    this.buffer = '';
    return parsed ? [parsed] : [];
  }
}

function parseEventBlock(block: string): ParsedSseMessage | null {
  let id: string | undefined;
  let event = 'message';
  const dataLines: string[] = [];

  for (const line of block.split('\n')) {
    if (line.length === 0 || line.startsWith(':')) {
      continue;
    }
    const colonIndex = line.indexOf(':');
    const field = colonIndex === -1 ? line : line.slice(0, colonIndex);
    let value = colonIndex === -1 ? '' : line.slice(colonIndex + 1);
    if (value.startsWith(' ')) {
      value = value.slice(1);
    }

    if (field === 'id') {
      id = value;
    } else if (field === 'event') {
      event = value || 'message';
    } else if (field === 'data') {
      dataLines.push(value);
    }
  }

  if (dataLines.length === 0) {
    return null;
  }

  return {
    id,
    event,
    data: dataLines.join('\n'),
  };
}

export function computeReconnectDelayMs(
  attempt: number,
  options: { baseMs?: number; maxMs?: number; randomFn?: () => number } = {},
): number {
  const baseMs = options.baseMs ?? 1000;
  const maxMs = options.maxMs ?? 10_000;
  const randomFn = options.randomFn ?? Math.random;
  const exp = Math.min(maxMs, baseMs * Math.pow(2, Math.max(0, attempt)));
  // Apply +/- 25% jitter to prevent thundering-herd reconnects on server recycle.
  const jitterFactor = 0.75 + randomFn() * 0.5;
  return Math.round(Math.min(maxMs, exp * jitterFactor));
}

export type StreamConnectionState =
  | 'idle'
  | 'connecting'
  | 'connected'
  | 'reconnecting'
  | 'closed'
  | 'error';

export interface OrderTrackingHandlers {
  onSnapshot: (snapshot: OrderTrackingSnapshot) => void;
  onEvent: (event: TrackingEvent) => void;
  onHeartbeat?: (heartbeat: HeartbeatEvent) => void;
  onStateChange?: (state: StreamConnectionState) => void;
  onError?: (error: Error) => void;
}

export interface TrackingStreamOptions {
  orderId: string;
  signal: AbortSignal;
  handlers: OrderTrackingHandlers;
  tokenStorage?: TokenStorage;
  fetchImpl?: typeof fetch;
  baseReconnectMs?: number;
  maxReconnectMs?: number;
  randomFn?: () => number;
  onUnauthorized?: () => void;
}

export function getOrderTrackingSnapshot(
  orderId: string,
  signal?: AbortSignal,
): Promise<OrderTrackingSnapshot> {
  return apiClient<OrderTrackingSnapshot>(`/api/orders/${encodeURIComponent(orderId)}/tracking`, {
    method: 'GET',
    auth: true,
    signal,
  });
}

function isTerminalStatus(status: string | undefined): boolean {
  return status === 'DELIVERED' || status === 'CANCELLED';
}

function sleepWithAbort(ms: number, signal: AbortSignal): Promise<boolean> {
  return new Promise((resolve) => {
    if (signal.aborted) {
      resolve(false);
      return;
    }
    const timer = window.setTimeout(() => {
      signal.removeEventListener('abort', onAbort);
      resolve(true);
    }, ms);
    const onAbort = () => {
      window.clearTimeout(timer);
      resolve(false);
    };
    signal.addEventListener('abort', onAbort, { once: true });
  });
}

/**
 * Authenticated SSE stream client using fetch() + ReadableStream + AbortController.
 * - Sends JWT strictly via Authorization: Bearer header (never in query string).
 * - Never uses native EventSource.
 * - Recovers via GET /api/orders/{id}/tracking on reconnect and replaces state on SNAPSHOT.
 * - Stops reconnecting cleanly on ORDER_TERMINAL (DELIVERED/CANCELLED) or abort.
 */
export async function connectOrderTrackingStream(options: TrackingStreamOptions): Promise<void> {
  const {
    orderId,
    signal,
    handlers,
    tokenStorage = defaultTokenStorage,
    fetchImpl = fetch,
    baseReconnectMs = 1000,
    maxReconnectMs = 10_000,
    randomFn = Math.random,
    onUnauthorized,
  } = options;

  let attempt = 0;
  let reachedTerminal = false;

  const dispatchMessage = (msg: ParsedSseMessage): void => {
    if (msg.event === 'SNAPSHOT') {
      const snapshot = JSON.parse(msg.data) as OrderTrackingSnapshot;
      handlers.onSnapshot(snapshot);
      if (isTerminalStatus(snapshot.status)) {
        reachedTerminal = true;
      }
      return;
    }

    if (msg.event === 'HEARTBEAT') {
      const heartbeat = JSON.parse(msg.data) as HeartbeatEvent;
      handlers.onHeartbeat?.(heartbeat);
      return;
    }

    if (
      msg.event === 'LOCATION_UPDATE' ||
      msg.event === 'STATUS_CHANGE' ||
      msg.event === 'RIDER_ASSIGNED' ||
      msg.event === 'ORDER_TERMINAL'
    ) {
      const event = JSON.parse(msg.data) as TrackingEvent;
      handlers.onEvent(event);
      if (msg.event === 'ORDER_TERMINAL' || isTerminalStatus(event.orderStatus)) {
        reachedTerminal = true;
      }
    }
  };

  while (!signal.aborted && !reachedTerminal) {
    const token = tokenStorage.getToken();
    if (!token) {
      handlers.onStateChange?.('error');
      onUnauthorized?.();
      return;
    }

    handlers.onStateChange?.(attempt === 0 ? 'connecting' : 'reconnecting');

    if (attempt > 0) {
      // Fresh snapshot recovery immediately upon reconnect attempt.
      try {
        const snapshotResp = await fetchImpl(
          buildApiUrl(`/api/orders/${encodeURIComponent(orderId)}/tracking`),
          {
            method: 'GET',
            headers: {
              Accept: 'application/json',
              Authorization: `Bearer ${token}`,
            },
            signal,
          },
        );
        if (snapshotResp.ok) {
          const snapshot = (await snapshotResp.json()) as OrderTrackingSnapshot;
          handlers.onSnapshot(snapshot);
          if (isTerminalStatus(snapshot.status)) {
            handlers.onStateChange?.('closed');
            return;
          }
        }
      } catch {
        // Proceed to stream reconnect attempt if snapshot fetch fails transiently.
      }
    }

    try {
      const response = await fetchImpl(
        buildApiUrl(`/api/orders/${encodeURIComponent(orderId)}/track`),
        {
          method: 'GET',
          headers: {
            Accept: 'text/event-stream',
            Authorization: `Bearer ${token}`,
            'Cache-Control': 'no-cache',
          },
          signal,
        },
      );

      if (!response.ok) {
        let payload: unknown = null;
        try {
          if ((response.headers.get('content-type') ?? '').includes('application/json')) {
            payload = await response.json();
          }
        } catch {
          payload = null;
        }
        const err = parseBackendError(response.status, response.statusText, payload);
        handlers.onError?.(err);
        if (response.status === 401) {
          handlers.onStateChange?.('error');
          onUnauthorized?.();
          return;
        }
        if (response.status === 403 || response.status === 404) {
          handlers.onStateChange?.('error');
          return;
        }
        throw err;
      }

      if (!response.body) {
        throw new Error('Tracking stream response has no readable body.');
      }

      attempt = 0;
      handlers.onStateChange?.('connected');

      const parser = new SseChunkParser();
      const reader = response.body.getReader();
      const decoder = new TextDecoder('utf-8');

      try {
        while (!signal.aborted && !reachedTerminal) {
          const { value, done } = await reader.read();
          if (done) {
            break;
          }
          const text = decoder.decode(value, { stream: true });
          for (const msg of parser.feed(text)) {
            dispatchMessage(msg);
          }
        }
        for (const msg of parser.flush()) {
          dispatchMessage(msg);
        }
      } finally {
        reader.releaseLock();
      }

      if (reachedTerminal || signal.aborted) {
        handlers.onStateChange?.('closed');
        return;
      }
    } catch (error) {
      if (signal.aborted) {
        handlers.onStateChange?.('closed');
        return;
      }
      const err = error instanceof Error ? error : new Error('Tracking stream disconnected.');
      handlers.onError?.(err);
    }

    const delayMs = computeReconnectDelayMs(attempt, {
      baseMs: baseReconnectMs,
      maxMs: maxReconnectMs,
      randomFn,
    });
    attempt += 1;
    handlers.onStateChange?.('reconnecting');
    const shouldContinue = await sleepWithAbort(delayMs, signal);
    if (!shouldContinue) {
      handlers.onStateChange?.('closed');
      return;
    }
  }
}
