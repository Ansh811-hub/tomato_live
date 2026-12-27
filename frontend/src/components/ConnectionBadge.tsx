import { Loader2, Radio, WifiOff } from 'lucide-react';
import type { StreamConnectionState } from '../services/trackingService';
import { Badge } from './Badge';

export function ConnectionBadge({ state }: { state: StreamConnectionState }) {
  switch (state) {
    case 'connected':
      return (
        <Badge variant="solid" icon={<Radio className="h-3 w-3" aria-hidden="true" />}>
          Live
        </Badge>
      );
    case 'connecting':
    case 'reconnecting':
      return (
        <Badge
          variant="subtle"
          icon={<Loader2 className="h-3 w-3 animate-spin" aria-hidden="true" />}
        >
          {state === 'connecting' ? 'Connecting' : 'Reconnecting'}
        </Badge>
      );
    case 'closed':
      return <Badge variant="outline">Stream closed</Badge>;
    case 'error':
      return (
        <Badge variant="outline" icon={<WifiOff className="h-3 w-3" aria-hidden="true" />}>
          Disconnected
        </Badge>
      );
    case 'idle':
      return <Badge variant="outline">Idle</Badge>;
  }
}
