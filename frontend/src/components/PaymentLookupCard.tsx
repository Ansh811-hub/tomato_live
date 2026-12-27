import { useState, type FormEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import { CreditCard, Search } from 'lucide-react';
import { paymentService } from '../services/paymentService';
import { formatCurrency, formatDateTime, isValidUuid } from '../utils/format';
import { Badge } from './Badge';
import { Button } from './Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from './Card';
import { CopyIdButton } from './CopyIdButton';
import { EmptyState } from './EmptyState';
import { ErrorBanner } from './ErrorBanner';
import { Input } from './Input';
import { Skeleton } from './Skeleton';

interface PaymentLookupCardProps {
  title?: string;
  description?: string;
  initialPaymentId?: string;
}

export function PaymentLookupCard({
  title = 'Inspect payment',
  description = 'Look up a payment record using GET /api/payments/{id}.',
  initialPaymentId = '',
}: PaymentLookupCardProps) {
  const [inputId, setInputId] = useState(initialPaymentId);
  const [submittedId, setSubmittedId] = useState(
    initialPaymentId && isValidUuid(initialPaymentId) ? initialPaymentId : '',
  );
  const [validationError, setValidationError] = useState<string | null>(null);

  const query = useQuery({
    queryKey: ['payment', submittedId],
    queryFn: ({ signal }) => paymentService.getPaymentById(submittedId, signal),
    enabled: submittedId.length > 0,
  });

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = inputId.trim();
    if (!isValidUuid(trimmed)) {
      setValidationError('Enter a valid payment UUID.');
      return;
    }
    setValidationError(null);
    setSubmittedId(trimmed);
  };

  return (
    <Card>
      <CardHeader>
        <CardTitle className="text-base">{title}</CardTitle>
        <CardDescription>{description}</CardDescription>
      </CardHeader>
      <CardContent className="space-y-5">
        <form onSubmit={handleSubmit} className="flex flex-col gap-3 sm:flex-row sm:items-start">
          <div className="flex-1">
            <Input
              label="Payment ID"
              placeholder="00000000-0000-0000-0000-000000000000"
              value={inputId}
              onChange={(e) => setInputId(e.target.value)}
              error={validationError ?? undefined}
            />
          </div>
          <Button type="submit" className="sm:mt-6" isLoading={query.isFetching}>
            <Search className="h-4 w-4" aria-hidden="true" />
            Look up
          </Button>
        </form>

        {query.isLoading && (
          <div className="space-y-2">
            <Skeleton className="h-5 w-32" />
            <Skeleton className="h-24 w-full" />
          </div>
        )}

        {query.error && <ErrorBanner error={query.error} onRetry={() => void query.refetch()} />}

        {query.data && (
          <dl className="grid grid-cols-1 gap-4 rounded-lg border border-border bg-surface-subtle/50 p-4 text-sm sm:grid-cols-2">
            <div>
              <dt className="text-xs text-fg-muted">Payment ID</dt>
              <dd className="mt-1">
                <CopyIdButton value={query.data.id} compact={false} />
              </dd>
            </div>
            <div>
              <dt className="text-xs text-fg-muted">Order ID</dt>
              <dd className="mt-1">
                <CopyIdButton value={query.data.orderId} compact={false} />
              </dd>
            </div>
            <div>
              <dt className="text-xs text-fg-muted">Status</dt>
              <dd className="mt-1">
                <Badge variant={query.data.status === 'SUCCEEDED' ? 'solid' : 'outline'}>
                  {query.data.status}
                </Badge>
              </dd>
            </div>
            <div>
              <dt className="text-xs text-fg-muted">Amount</dt>
              <dd className="mt-1 font-medium text-fg">
                {formatCurrency(query.data.amount, query.data.currency)}
              </dd>
            </div>
            <div>
              <dt className="text-xs text-fg-muted">Provider</dt>
              <dd className="mt-1 text-fg">{query.data.provider}</dd>
            </div>
            <div>
              <dt className="text-xs text-fg-muted">Provider reference</dt>
              <dd className="mt-1 font-mono text-xs text-fg">{query.data.providerReference}</dd>
            </div>
            <div>
              <dt className="text-xs text-fg-muted">Updated</dt>
              <dd className="mt-1 text-fg">{formatDateTime(query.data.updatedAt)}</dd>
            </div>
            <div>
              <dt className="text-xs text-fg-muted">Failure reason</dt>
              <dd className="mt-1 text-fg">{query.data.failureReason ?? '—'}</dd>
            </div>
          </dl>
        )}

        {!submittedId && !query.isLoading && (
          <EmptyState
            icon={<CreditCard className="h-5 w-5" aria-hidden="true" />}
            title="No payment selected"
            description="Paste a payment UUID above to inspect its verified server status."
          />
        )}
      </CardContent>
    </Card>
  );
}
