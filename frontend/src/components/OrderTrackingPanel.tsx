import { useCallback, useEffect, useState } from 'react';
import { MapPin, RefreshCw, User } from 'lucide-react';
import type { OrderTrackingSnapshot, TrackingEvent } from '../api/types';
import { useOrderTracking } from '../hooks/useOrderTracking';
import { getOrderTrackingSnapshot } from '../services/trackingService';
import { formatDateTime, formatTime } from '../utils/format';
import { Badge } from './Badge';
import { Button } from './Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from './Card';
import { ConnectionBadge } from './ConnectionBadge';
import { CopyIdButton } from './CopyIdButton';
import { ErrorBanner } from './ErrorBanner';
import { EtaCard } from './EtaCard';
import { LiveTrackingMap } from './LiveTrackingMap';
import { OrderStatusBadge } from './OrderStatusBadge';
import { OrderTimeline } from './OrderTimeline';
import { Skeleton } from './Skeleton';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from './Table';

interface OrderTrackingPanelProps {
  orderId: string;
  showEventTable?: boolean;
}

export function OrderTrackingPanel({
  orderId,
  showEventTable = false,
}: OrderTrackingPanelProps) {
  const { snapshot, lastEvent, lastHeartbeatAt, connectionState, error } =
    useOrderTracking(orderId);
  const [manualSnapshot, setManualSnapshot] = useState<OrderTrackingSnapshot | null>(null);
  const [manualError, setManualError] = useState<unknown>(null);
  const [refreshing, setRefreshing] = useState(false);
  const [events, setEvents] = useState<TrackingEvent[]>([]);

  const activeSnapshot = manualSnapshot && (!snapshot || manualSnapshot.snapshotAt >= snapshot.snapshotAt)
    ? manualSnapshot
    : snapshot;

  // Record incoming distinct events for optional inspector table.
  useEffect(() => {
    if (!lastEvent) return;
    setEvents((prev) =>
      prev.some((e) => e.eventId === lastEvent.eventId)
        ? prev
        : [lastEvent, ...prev].slice(0, 25),
    );
  }, [lastEvent]);

  const handleManualRefresh = useCallback(async () => {
    setRefreshing(true);
    setManualError(null);
    try {
      const fresh = await getOrderTrackingSnapshot(orderId);
      setManualSnapshot(fresh);
    } catch (err) {
      setManualError(err);
    } finally {
      setRefreshing(false);
    }
  }, [orderId]);

  return (
    <div className="space-y-4">
      <Card>
        <CardHeader className="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
          <div className="space-y-1">
            <div className="flex flex-wrap items-center gap-2">
              <CardTitle className="text-base">Live tracking</CardTitle>
              <ConnectionBadge state={connectionState} />
            </div>
            <CardDescription className="flex flex-wrap items-center gap-2">
              <span>Order</span>
              <CopyIdButton value={orderId} />
              {lastHeartbeatAt && <span>· Heartbeat {formatTime(lastHeartbeatAt)}</span>}
            </CardDescription>
          </div>
          <Button variant="outline" size="sm" onClick={() => void handleManualRefresh()} isLoading={refreshing}>
            <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
            Refresh snapshot
          </Button>
        </CardHeader>

        <CardContent className="space-y-5">
          {Boolean(error || manualError) && (
            <ErrorBanner error={manualError ?? error} onRetry={() => void handleManualRefresh()} />
          )}

          {!activeSnapshot && !error && !manualError && (
            <div className="space-y-3">
              <Skeleton className="h-12 w-full" />
              <Skeleton className="h-24 w-full" />
            </div>
          )}

          {activeSnapshot && (
            <>
              <div className="flex flex-wrap items-center gap-2">
                <OrderStatusBadge status={activeSnapshot.status} />
                <Badge variant={activeSnapshot.paymentStatus === 'PAID' ? 'solid' : 'outline'}>
                  Payment: {activeSnapshot.paymentStatus}
                </Badge>
                {activeSnapshot.assignedRiderId ? (
                  <Badge variant={activeSnapshot.riderOnline ? 'subtle' : 'outline'}>
                    {activeSnapshot.riderOnline ? 'Rider online' : 'Rider offline / stale'}
                  </Badge>
                ) : (
                  <Badge variant="outline">Rider unassigned</Badge>
                )}
              </div>

              <OrderTimeline status={activeSnapshot.status} />

              <LiveTrackingMap
                latitude={activeSnapshot.latitude}
                longitude={activeSnapshot.longitude}
                riderOnline={activeSnapshot.riderOnline}
                etaMinutes={activeSnapshot.eta?.estimatedMinutes ?? null}
                distanceKm={activeSnapshot.eta?.distanceKm ?? null}
              />

              <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
                <EtaCard eta={activeSnapshot.eta} />

                <div className="rounded-lg border border-border bg-surface p-4 text-sm">
                  <div className="flex items-center gap-2 font-medium text-fg">
                    <MapPin className="h-4 w-4" aria-hidden="true" />
                    <span>Rider location</span>
                  </div>
                  {activeSnapshot.assignedRiderId ? (
                    <div className="mt-2 space-y-1.5 text-xs text-fg-muted">
                      <div className="flex items-center gap-1.5">
                        <User className="h-3.5 w-3.5" aria-hidden="true" />
                        <CopyIdButton value={activeSnapshot.assignedRiderId} />
                      </div>
                      {activeSnapshot.riderOnline &&
                      activeSnapshot.latitude !== null &&
                      activeSnapshot.longitude !== null ? (
                        <p className="font-mono text-sm text-fg">
                          {activeSnapshot.latitude.toFixed(5)}, {activeSnapshot.longitude.toFixed(5)}
                        </p>
                      ) : (
                        <p>Location hidden while rider is offline or stale (&gt;60s).</p>
                      )}
                      <p>Last update: {formatDateTime(activeSnapshot.lastLocationUpdateAt)}</p>
                    </div>
                  ) : (
                    <p className="mt-2 text-xs text-fg-muted">
                      No rider assigned yet. Dispatch initiates automatically once the order is PAID and READY.
                    </p>
                  )}
                </div>
              </div>
            </>
          )}
        </CardContent>
      </Card>

      {showEventTable && (
        <div className="space-y-2">
          <h3 className="text-sm font-semibold text-fg">Recent stream events ({events.length})</h3>
          {events.length === 0 ? (
            <p className="rounded-lg border border-dashed border-border bg-surface-subtle/50 px-4 py-6 text-center text-xs text-fg-muted">
              No incremental SSE events received yet during this session.
            </p>
          ) : (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Time</TableHead>
                  <TableHead>Event</TableHead>
                  <TableHead>Order Status</TableHead>
                  <TableHead>Coordinates</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {events.map((ev) => (
                  <TableRow key={ev.eventId}>
                    <TableCell className="whitespace-nowrap text-xs text-fg-muted">
                      {formatTime(ev.timestamp)}
                    </TableCell>
                    <TableCell>
                      <Badge variant="outline">{ev.type}</Badge>
                    </TableCell>
                    <TableCell>
                      <OrderStatusBadge status={ev.orderStatus} />
                    </TableCell>
                    <TableCell className="font-mono text-xs text-fg-muted">
                      {ev.latitude !== null && ev.longitude !== null
                        ? `${ev.latitude.toFixed(5)}, ${ev.longitude.toFixed(5)}`
                        : '—'}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
        </div>
      )}
    </div>
  );
}
