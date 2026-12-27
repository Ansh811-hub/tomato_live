import { Check, XCircle } from 'lucide-react';
import type { OrderStatus } from '../api/types';
import { ORDER_LIFECYCLE_STEPS, statusLabel } from '../utils/orderTransitions';
import { cn } from '../utils/cn';

interface OrderTimelineProps {
  status: OrderStatus;
}

export function OrderTimeline({ status }: OrderTimelineProps) {
  if (status === 'CANCELLED') {
    return (
      <div className="flex items-center gap-2.5 rounded-md border border-border-strong bg-surface-subtle px-4 py-3 text-sm font-medium text-fg">
        <XCircle className="h-4 w-4 shrink-0" aria-hidden="true" />
        <span>This order has been cancelled.</span>
      </div>
    );
  }

  const currentIdx = ORDER_LIFECYCLE_STEPS.indexOf(status);

  return (
    <ol aria-label="Order progress" className="grid grid-cols-1 gap-3 sm:grid-cols-5">
      {ORDER_LIFECYCLE_STEPS.map((step, idx) => {
        const done = idx < currentIdx;
        const active = idx === currentIdx;
        return (
          <li
            key={step}
            aria-current={active ? 'step' : undefined}
            className="flex items-center gap-2.5 sm:flex-col sm:items-start sm:gap-2"
          >
            <div className="flex w-full items-center gap-2">
              <span
                className={cn(
                  'flex h-6 w-6 shrink-0 items-center justify-center rounded-sm border text-xs font-medium',
                  done || active
                    ? 'border-accent bg-accent text-accent-fg'
                    : 'border-border bg-surface text-fg-muted',
                )}
              >
                {done ? <Check className="h-3.5 w-3.5" aria-hidden="true" /> : idx + 1}
              </span>
              {idx < ORDER_LIFECYCLE_STEPS.length - 1 && (
                <span
                  aria-hidden="true"
                  className={cn(
                    'hidden h-px flex-1 sm:block',
                    done ? 'bg-accent' : 'bg-border',
                  )}
                />
              )}
            </div>
            <span
              className={cn(
                'text-xs font-medium',
                active || done ? 'text-fg' : 'text-fg-muted',
              )}
            >
              {statusLabel(step)}
            </span>
          </li>
        );
      })}
    </ol>
  );
}
