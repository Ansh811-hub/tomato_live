import { MapPin, Navigation } from 'lucide-react';

interface LiveTrackingMapProps {
  latitude: number | null;
  longitude: number | null;
  riderOnline: boolean | null;
  etaMinutes?: number | null;
  distanceKm?: number | null;
}

/**
 * Dependency-free monochrome coordinate radar/map displaying the live rider position
 * relative to the active tracking viewport without external tile-server dependencies.
 */
export function LiveTrackingMap({
  latitude,
  longitude,
  riderOnline,
  etaMinutes,
  distanceKm,
}: LiveTrackingMapProps) {
  const hasCoords = riderOnline && latitude !== null && longitude !== null;

  // Map small coordinate delta around Sector 62 center onto SVG viewport deterministically.
  const centerLat = 28.6279;
  const centerLng = 77.3649;
  const x = hasCoords
    ? Math.max(18, Math.min(82, 50 + (longitude - centerLng) * 1400))
    : 50;
  const y = hasCoords
    ? Math.max(18, Math.min(82, 50 - (latitude - centerLat) * 1400))
    : 50;

  return (
    <div className="overflow-hidden rounded-lg border border-border bg-surface-subtle">
      <div className="flex items-center justify-between border-b border-border bg-surface px-4 py-2 text-xs">
        <span className="flex items-center gap-1.5 font-medium text-fg">
          <MapPin className="h-3.5 w-3.5" aria-hidden="true" />
          Live coordinate map
        </span>
        <span className="font-mono text-fg-muted">
          {hasCoords ? `${latitude.toFixed(5)}, ${longitude.toFixed(5)}` : 'Waiting for fresh GPS'}
        </span>
      </div>

      <div className="relative h-56 w-full">
        <svg
          viewBox="0 0 100 100"
          preserveAspectRatio="none"
          className="h-full w-full text-border"
          role="img"
          aria-label={hasCoords ? `Rider located at ${latitude.toFixed(4)}, ${longitude.toFixed(4)}` : 'Rider location unavailable'}
        >
          {/* Monochrome street grid */}
          {[15, 30, 45, 60, 75, 90].map((pos) => (
            <g key={pos}>
              <line x1={pos} y1="0" x2={pos} y2="100" stroke="currentColor" strokeWidth="0.35" />
              <line x1="0" y1={pos} x2="100" y2={pos} stroke="currentColor" strokeWidth="0.35" />
            </g>
          ))}
          {/* Reference zone circle */}
          <circle
            cx="50"
            cy="50"
            r="26"
            fill="none"
            stroke="currentColor"
            strokeWidth="0.6"
            strokeDasharray="2 2"
          />
          {/* Route vector from zone center to rider */}
          {hasCoords && (
            <line
              x1="50"
              y1="50"
              x2={x}
              y2={y}
              className="stroke-fg"
              strokeWidth="0.7"
              strokeDasharray="2 1.5"
            />
          )}
          {/* Pickup / reference hub pin */}
          <circle cx="50" cy="50" r="2.2" className="fill-fg-muted" />
          {/* Live rider marker */}
          {hasCoords && (
            <g>
              <circle cx={x} cy={y} r="5.5" className="fill-fg/15" />
              <circle cx={x} cy={y} r="2.8" className="fill-fg" />
            </g>
          )}
        </svg>

        <div className="pointer-events-none absolute right-3 bottom-3 flex items-center gap-3 rounded-md border border-border bg-surface/95 px-3 py-1.5 text-xs text-fg shadow-[var(--shadow-subtle)]">
          <span className="flex items-center gap-1 font-medium">
            <Navigation className="h-3 w-3" aria-hidden="true" />
            {etaMinutes !== null && etaMinutes !== undefined ? `${etaMinutes} min ETA` : 'ETA pending'}
          </span>
          {distanceKm !== null && distanceKm !== undefined && (
            <span className="text-fg-muted">{distanceKm.toFixed(1)} km</span>
          )}
        </div>
      </div>
    </div>
  );
}
