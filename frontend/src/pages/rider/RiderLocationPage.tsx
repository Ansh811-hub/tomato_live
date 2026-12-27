import { useCallback, useEffect, useRef, useState } from 'react';
import { MapPin, Pause, Play, Radio, Send } from 'lucide-react';
import { useAuth } from '../../auth/authContext';
import type { RiderLocationResponse, UpdateRiderLocationRequest } from '../../api/types';
import { riderService } from '../../services/riderService';
import { formatDateTime } from '../../utils/format';
import { Badge } from '../../components/Badge';
import { Button } from '../../components/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/Card';
import { ErrorBanner } from '../../components/ErrorBanner';
import { Input } from '../../components/Input';
import { useToast } from '../../components/toastContext';

const PING_INTERVAL_MS = 5_000;

function parseCoordinates(latStr: string, lngStr: string): { latitude: number; longitude: number } | null {
  const lat = Number(latStr);
  const lng = Number(lngStr);
  if (
    !latStr.trim() ||
    !lngStr.trim() ||
    !Number.isFinite(lat) ||
    !Number.isFinite(lng) ||
    lat < -90 ||
    lat > 90 ||
    lng < -180 ||
    lng > 180
  ) {
    return null;
  }
  return { latitude: lat, longitude: lng };
}

export function RiderLocationPage() {
  const { user } = useAuth();
  const { notify } = useToast();
  const riderId = user?.id ?? '';

  const [latInput, setLatInput] = useState('28.6279');
  const [lngInput, setLngInput] = useState('77.3649');
  const [coordError, setCoordError] = useState<string | null>(null);
  const [lastResponse, setLastResponse] = useState<RiderLocationResponse | null>(null);
  const [error, setError] = useState<unknown>(null);
  const [isSending, setIsSending] = useState(false);
  const [autoPublish, setAutoPublish] = useState(false);
  const [useBrowserGeo, setUseBrowserGeo] = useState(false);
  const [pingCount, setPingCount] = useState(0);

  const abortRef = useRef<AbortController | null>(null);
  const latRef = useRef(latInput);
  const lngRef = useRef(lngInput);
  useEffect(() => {
    latRef.current = latInput;
    lngRef.current = lngInput;
  }, [latInput, lngInput]);

  useEffect(() => {
    return () => {
      abortRef.current?.abort();
    };
  }, []);

  const sendLocation = useCallback(
    async (explicitAvailability?: boolean, overrideCoords?: { latitude: number; longitude: number }) => {
      if (!riderId) return;
      const coords = overrideCoords ?? parseCoordinates(latRef.current, lngRef.current);
      if (!coords) {
        setCoordError('Enter valid coordinates: latitude -90..90, longitude -180..180.');
        return;
      }

      setCoordError(null);
      setError(null);
      setIsSending(true);

      abortRef.current?.abort();
      const controller = new AbortController();
      abortRef.current = controller;

      // IMPORTANT: Routine GPS pings omit `available` so backend preserves current shift state.
      const payload: UpdateRiderLocationRequest =
        explicitAvailability === undefined
          ? { latitude: coords.latitude, longitude: coords.longitude }
          : { latitude: coords.latitude, longitude: coords.longitude, available: explicitAvailability };

      try {
        const res = await riderService.updateLocation(riderId, payload, controller.signal);
        setLastResponse(res);
        setPingCount((c) => c + 1);
        if (explicitAvailability === true) {
          notify({ title: 'You are online', description: 'Marked available for dispatch.' });
        } else if (explicitAvailability === false) {
          notify({ title: 'Shift paused', description: 'Removed from available dispatch pool.' });
        }
      } catch (err) {
        if ((err as Error)?.name !== 'AbortError') {
          setError(err);
        }
      } finally {
        setIsSending(false);
      }
    },
    [notify, riderId],
  );

  const resolveAndPing = useCallback(() => {
    if (useBrowserGeo && typeof navigator !== 'undefined' && navigator.geolocation) {
      navigator.geolocation.getCurrentPosition(
        (pos) => {
          const coords = {
            latitude: pos.coords.latitude,
            longitude: pos.coords.longitude,
          };
          setLatInput(coords.latitude.toFixed(6));
          setLngInput(coords.longitude.toFixed(6));
          void sendLocation(undefined, coords);
        },
        (geoErr) => {
          setCoordError(
            geoErr.code === 1
              ? 'Location permission denied — grant permission or publish manual coordinates.'
              : 'Browser geolocation unavailable; using manual coordinates.',
          );
          void sendLocation(undefined);
        },
        { enableHighAccuracy: true, timeout: 4_000 },
      );
      return;
    }
    void sendLocation(undefined);
  }, [sendLocation, useBrowserGeo]);

  useEffect(() => {
    if (!autoPublish) {
      return;
    }
    resolveAndPing();
    const timer = window.setInterval(resolveAndPing, PING_INTERVAL_MS);
    return () => {
      window.clearInterval(timer);
      abortRef.current?.abort();
    };
  }, [autoPublish, resolveAndPing]);

  return (
    <div className="space-y-6">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-fg">Location &amp; shift</h1>
        <p className="text-sm text-fg-muted">
          Control dispatch availability and publish GPS pings via POST /api/riders/&#123;id&#125;/location.
        </p>
      </div>

      {error !== null && <ErrorBanner error={error} onRetry={() => void sendLocation(undefined)} />}

      <div className="grid grid-cols-1 gap-6 lg:grid-cols-2">
        {/* Shift availability control */}
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Shift availability</CardTitle>
            <CardDescription>
              Explicitly sets <code className="font-mono text-xs">available: true/false</code>.
              Riders go offline automatically after 60 seconds without a GPS ping.
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <div className="flex flex-wrap items-center gap-2">
              {lastResponse ? (
                <>
                  <Badge variant={lastResponse.online ? 'solid' : 'outline'}>
                    {lastResponse.online ? 'Online' : 'Offline'}
                  </Badge>
                  <Badge variant={lastResponse.available ? 'solid' : 'subtle'}>
                    {lastResponse.available ? 'Available for offers' : 'Paused'}
                  </Badge>
                </>
              ) : (
                <Badge variant="outline">No ping sent this session</Badge>
              )}
            </div>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <Button
                variant="primary"
                className="w-full"
                isLoading={isSending}
                onClick={() => void sendLocation(true)}
              >
                <Play className="h-4 w-4" aria-hidden="true" />
                Go online
              </Button>
              <Button
                variant="outline"
                className="w-full"
                isLoading={isSending}
                onClick={() => {
                  setAutoPublish(false);
                  void sendLocation(false);
                }}
              >
                <Pause className="h-4 w-4" aria-hidden="true" />
                Pause shift
              </Button>
            </div>

            {lastResponse && (
              <dl className="grid grid-cols-2 gap-3 rounded-lg border border-border bg-surface-subtle/50 p-4 text-xs">
                <div>
                  <dt className="text-fg-muted">Last coordinates</dt>
                  <dd className="mt-1 font-mono text-fg">
                    {lastResponse.latitude.toFixed(5)}, {lastResponse.longitude.toFixed(5)}
                  </dd>
                </div>
                <div>
                  <dt className="text-fg-muted">Server timestamp</dt>
                  <dd className="mt-1 text-fg">{formatDateTime(lastResponse.updatedAt)}</dd>
                </div>
                <div>
                  <dt className="text-fg-muted">Session pings</dt>
                  <dd className="mt-1 font-medium text-fg">{pingCount}</dd>
                </div>
                <div>
                  <dt className="text-fg-muted">Auto-publish (5s)</dt>
                  <dd className="mt-1 text-fg">{autoPublish ? 'Running' : 'Stopped'}</dd>
                </div>
              </dl>
            )}
          </CardContent>
        </Card>

        {/* GPS publishing control */}
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <MapPin className="h-4 w-4" aria-hidden="true" />
              GPS publisher
            </CardTitle>
            <CardDescription>
              Routine pings omit <code className="font-mono text-xs">available</code> so your
              existing shift state is preserved by Redis.
            </CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <Input
                label="Latitude"
                type="number"
                step="any"
                value={latInput}
                onChange={(e) => setLatInput(e.target.value)}
                error={coordError ?? undefined}
              />
              <Input
                label="Longitude"
                type="number"
                step="any"
                value={lngInput}
                onChange={(e) => setLngInput(e.target.value)}
              />
            </div>

            <label className="flex cursor-pointer items-center gap-2 text-xs text-fg-muted">
              <input
                type="checkbox"
                checked={useBrowserGeo}
                onChange={(e) => setUseBrowserGeo(e.target.checked)}
                className="h-4 w-4 accent-fg"
              />
              <span>Use browser geolocation when auto-publishing (falls back to manual fields)</span>
            </label>

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <Button
                variant="outline"
                className="w-full"
                isLoading={isSending}
                onClick={() => void sendLocation(undefined)}
              >
                <Send className="h-4 w-4" aria-hidden="true" />
                Send single ping
              </Button>
              <Button
                variant={autoPublish ? 'primary' : 'outline'}
                className="w-full"
                onClick={() => setAutoPublish((prev) => !prev)}
              >
                <Radio className="h-4 w-4" aria-hidden="true" />
                {autoPublish ? 'Stop 5s auto-ping' : 'Start 5s auto-ping'}
              </Button>
            </div>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
