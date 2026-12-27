import { describe, expect, it, vi } from 'vitest';
import {
  SseChunkParser,
  computeReconnectDelayMs,
  connectOrderTrackingStream,
} from '../services/trackingService';
import { createSessionTokenStorage } from '../auth/tokenStorage';
import type { OrderTrackingSnapshot, TrackingEvent } from '../api/types';

function makeStream(chunks: string[]): ReadableStream<Uint8Array> {
  const encoder = new TextEncoder();
  return new ReadableStream<Uint8Array>({
    start(controller) {
      for (const chunk of chunks) {
        controller.enqueue(encoder.encode(chunk));
      }
      controller.close();
    },
  });
}

describe('SSE chunk parser and reconnect behavior', () => {
  it('parses partial TCP chunks, CRLF endings, comments, and multi-line data', () => {
    const parser = new SseChunkParser();
    expect(parser.feed(': keep-alive\r\n\r\nevent: SNAP')).toEqual([]);
    expect(parser.feed('SHOT\r\nid: 1\r\ndata: {"orderId":')).toEqual([]);
    const parsed = parser.feed('"abc"}\r\n\r\nevent: HEARTBEAT\ndata: {"ts":1}\n\n');

    expect(parsed).toEqual([
      { id: '1', event: 'SNAPSHOT', data: '{"orderId":"abc"}' },
      { id: undefined, event: 'HEARTBEAT', data: '{"ts":1}' },
    ]);
  });

  it('computes jittered exponential backoff within bounds', () => {
    const low = computeReconnectDelayMs(0, { baseMs: 1000, maxMs: 10_000, randomFn: () => 0 });
    const high = computeReconnectDelayMs(0, { baseMs: 1000, maxMs: 10_000, randomFn: () => 1 });
    const capped = computeReconnectDelayMs(10, { baseMs: 1000, maxMs: 10_000, randomFn: () => 1 });

    expect(low).toBe(750);
    expect(high).toBe(1250);
    expect(capped).toBe(10_000);
  });

  it('sends Bearer JWT header, recovers snapshot on reconnect, and stops on ORDER_TERMINAL', async () => {
    const storage = createSessionTokenStorage(null);
    storage.setSession('jwt-stream-token', 3600);

    const snapshot: OrderTrackingSnapshot = {
      orderId: 'order-1',
      status: 'READY',
      paymentStatus: 'PAID',
      assignedRiderId: 'rider-1',
      riderOnline: true,
      riderAvailable: false,
      latitude: 28.6279,
      longitude: 77.3649,
      lastLocationUpdateAt: '2026-12-27T12:00:00Z',
      eta: null,
      snapshotAt: '2026-12-27T12:00:00Z',
    };

    const terminalEvent: TrackingEvent = {
      eventId: 'evt-term',
      type: 'ORDER_TERMINAL',
      orderId: 'order-1',
      orderStatus: 'DELIVERED',
      riderId: 'rider-1',
      riderOnline: true,
      latitude: null,
      longitude: null,
      eta: null,
      timestamp: '2026-12-27T12:05:00Z',
    };

    const fetchMock = vi
      .fn<typeof fetch>()
      // Attempt 0: SSE stream drops cleanly after initial snapshot
      .mockResolvedValueOnce(
        new Response(makeStream([`event: SNAPSHOT\ndata: ${JSON.stringify(snapshot)}\n\n`]), {
          status: 200,
          headers: { 'Content-Type': 'text/event-stream' },
        }),
      )
      // Attempt 1: Snapshot recovery endpoint
      .mockResolvedValueOnce(
        new Response(JSON.stringify(snapshot), {
          status: 200,
          headers: { 'Content-Type': 'application/json' },
        }),
      )
      // Attempt 1: Reconnected SSE stream emits ORDER_TERMINAL
      .mockResolvedValueOnce(
        new Response(
          makeStream([`event: ORDER_TERMINAL\ndata: ${JSON.stringify(terminalEvent)}\n\n`]),
          {
            status: 200,
            headers: { 'Content-Type': 'text/event-stream' },
          },
        ),
      );

    const onSnapshot = vi.fn();
    const onEvent = vi.fn();
    const controller = new AbortController();

    await connectOrderTrackingStream({
      orderId: 'order-1',
      signal: controller.signal,
      tokenStorage: storage,
      fetchImpl: fetchMock,
      baseReconnectMs: 5,
      maxReconnectMs: 10,
      randomFn: () => 0.5,
      handlers: { onSnapshot, onEvent },
    });

    // Verify JWT sent strictly via Authorization header and NEVER in URL query string
    const firstUrl = String(fetchMock.mock.calls[0]![0]);
    const firstHeaders = fetchMock.mock.calls[0]![1]?.headers as Record<string, string>;
    expect(firstUrl).not.toContain('token=');
    expect(firstUrl).not.toContain('jwt');
    expect(firstHeaders.Authorization).toBe('Bearer jwt-stream-token');

    // Verify snapshot recovery ran on reconnect and terminal event stopped reconnecting
    expect(String(fetchMock.mock.calls[1]![0])).toContain('/api/orders/order-1/tracking');
    expect(onSnapshot).toHaveBeenCalledTimes(2);
    expect(onEvent).toHaveBeenCalledWith(terminalEvent);
    expect(fetchMock).toHaveBeenCalledTimes(3);
  });
});
