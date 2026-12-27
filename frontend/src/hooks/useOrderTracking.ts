import { useEffect, useState } from 'react';
import type { OrderTrackingSnapshot, TrackingEvent } from '../api/types';
import {
  connectOrderTrackingStream,
  type StreamConnectionState,
} from '../services/trackingService';
import { useAuth } from '../auth/authContext';

export interface UseOrderTrackingResult {
  snapshot: OrderTrackingSnapshot | null;
  lastEvent: TrackingEvent | null;
  lastHeartbeatAt: string | null;
  connectionState: StreamConnectionState;
  error: Error | null;
}

export function useOrderTracking(orderId: string | null): UseOrderTrackingResult {
  const { logout } = useAuth();
  const [snapshot, setSnapshot] = useState<OrderTrackingSnapshot | null>(null);
  const [lastEvent, setLastEvent] = useState<TrackingEvent | null>(null);
  const [lastHeartbeatAt, setLastHeartbeatAt] = useState<string | null>(null);
  const [connectionState, setConnectionState] = useState<StreamConnectionState>('idle');
  const [error, setError] = useState<Error | null>(null);

  useEffect(() => {
    if (!orderId) {
      setConnectionState('idle');
      return;
    }

    const controller = new AbortController();
    setError(null);

    void connectOrderTrackingStream({
      orderId,
      signal: controller.signal,
      onUnauthorized: logout,
      handlers: {
        onSnapshot: (nextSnapshot) => {
          setSnapshot(nextSnapshot);
          setError(null);
        },
        onEvent: (event) => {
          setLastEvent(event);
          setSnapshot((prev) =>
            prev
              ? {
                  ...prev,
                  status: event.orderStatus ?? prev.status,
                  assignedRiderId: event.riderId ?? prev.assignedRiderId,
                  riderOnline: event.riderOnline ?? prev.riderOnline,
                  latitude: event.latitude ?? prev.latitude,
                  longitude: event.longitude ?? prev.longitude,
                  eta: event.eta ?? prev.eta,
                  lastLocationUpdateAt: event.latitude !== null ? event.timestamp : prev.lastLocationUpdateAt,
                }
              : prev,
          );
        },
        onHeartbeat: (hb) => setLastHeartbeatAt(hb.timestamp),
        onStateChange: setConnectionState,
        onError: setError,
      },
    });

    return () => controller.abort();
  }, [logout, orderId]);

  return { snapshot, lastEvent, lastHeartbeatAt, connectionState, error };
}
