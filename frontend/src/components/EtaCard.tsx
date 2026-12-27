import { Clock, Info } from 'lucide-react';
import type { EtaEstimate } from '../api/types';
import { formatTime } from '../utils/format';
import { Badge } from './Badge';

export function EtaCard({ eta }: { eta: EtaEstimate | null }) {
  if (!eta || eta.method === 'UNAVAILABLE' || eta.estimatedMinutes === null) {
    return (
      <div className="rounded-lg border border-border bg-surface-subtle p-4">
        <div className="flex items-center gap-2 text-sm font-medium text-fg">
          <Clock className="h-4 w-4" aria-hidden="true" />
          <span>ETA unavailable</span>
        </div>
        <p className="mt-1 text-xs text-fg-muted">
          {eta?.note ?? 'Waiting for coordinates or an online rider location.'}
        </p>
      </div>
    );
  }

  return (
    <div className="rounded-lg border border-border bg-surface p-4">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex items-baseline gap-2">
          <span className="text-3xl font-semibold tracking-tight text-fg">
            {eta.estimatedMinutes} min
          </span>
          {eta.estimatedArrivalAt && (
            <span className="text-xs text-fg-muted">
              around {formatTime(eta.estimatedArrivalAt)}
            </span>
          )}
        </div>
        <div className="flex items-center gap-1.5">
          <Badge variant="outline">{eta.method.replace(/_/g, ' ')}</Badge>
          {eta.uncertain && <Badge variant="subtle">Uncertain</Badge>}
        </div>
      </div>
      <p className="mt-2 flex items-start gap-1.5 text-xs text-fg-muted">
        <Info className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
        <span>
          {eta.distanceKm !== null ? `${eta.distanceKm.toFixed(2)} km · ` : ''}
          {eta.note}
        </span>
      </p>
    </div>
  );
}
