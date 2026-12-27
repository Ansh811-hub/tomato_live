import { useState, type FormEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { MapPin, Search } from 'lucide-react';
import { orderService } from '../../services/orderService';
import { isValidUuid } from '../../utils/format';
import { Button } from '../../components/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/Card';
import { CopyIdButton } from '../../components/CopyIdButton';
import { EmptyState } from '../../components/EmptyState';
import { Input } from '../../components/Input';
import { OrderStatusBadge } from '../../components/OrderStatusBadge';
import { OrderTrackingPanel } from '../../components/OrderTrackingPanel';

export function AdminTrackingPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const initialParam = searchParams.get('orderId') ?? '';
  const initialValid = isValidUuid(initialParam) ? initialParam.trim() : '';

  const [inputId, setInputId] = useState(initialValid);
  const [activeOrderId, setActiveOrderId] = useState(initialValid);
  const [validationError, setValidationError] = useState<string | null>(null);

  const ordersQuery = useQuery({
    queryKey: ['orders', 'admin', 20],
    queryFn: ({ signal }) => orderService.listOrders(20, signal),
  });

  const handleSelectOrder = (orderId: string) => {
    setInputId(orderId);
    setActiveOrderId(orderId);
    setValidationError(null);
    setSearchParams({ orderId }, { replace: true });
  };

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = inputId.trim();
    if (!isValidUuid(trimmed)) {
      setValidationError('Enter a valid order UUID.');
      return;
    }
    handleSelectOrder(trimmed);
  };

  return (
    <div className="space-y-6">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-fg">Tracking inspector</h1>
        <p className="text-sm text-fg-muted">
          Observe authenticated SSE tracking streams, snapshots, and incremental event logs.
        </p>
      </div>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">Select order stream</CardTitle>
          <CardDescription>
            Paste an order UUID or choose from recent platform orders below.
          </CardDescription>
        </CardHeader>
        <CardContent className="space-y-4">
          <form onSubmit={handleSubmit} className="flex flex-col gap-2 sm:flex-row sm:items-start">
            <div className="flex-1">
              <Input
                label="Order ID"
                placeholder="00000000-0000-0000-0000-000000000000"
                value={inputId}
                onChange={(e) => setInputId(e.target.value)}
                error={validationError ?? undefined}
              />
            </div>
            <Button type="submit" className="sm:mt-6">
              <Search className="h-4 w-4" aria-hidden="true" />
              Observe stream
            </Button>
          </form>

          {(ordersQuery.data?.length ?? 0) > 0 && (
            <div className="space-y-2">
              <p className="text-xs font-medium text-fg-muted">Recent orders</p>
              <div className="flex flex-wrap gap-2">
                {ordersQuery.data?.slice(0, 8).map((order) => (
                  <button
                    key={order.id}
                    type="button"
                    onClick={() => handleSelectOrder(order.id)}
                    className={`flex items-center gap-2 rounded-md border px-2.5 py-1.5 text-xs transition-colors ${
                      activeOrderId === order.id
                        ? 'border-fg bg-surface-subtle text-fg'
                        : 'border-border bg-surface text-fg-muted hover:border-border-strong hover:text-fg'
                    }`}
                  >
                    <CopyIdButton value={order.id} />
                    <OrderStatusBadge status={order.status} />
                  </button>
                ))}
              </div>
            </div>
          )}
        </CardContent>
      </Card>

      {activeOrderId ? (
        <OrderTrackingPanel key={activeOrderId} orderId={activeOrderId} showEventTable />
      ) : (
        <EmptyState
          icon={<MapPin className="h-5 w-5" aria-hidden="true" />}
          title="No stream selected"
          description="Enter or pick an order UUID to subscribe to GET /api/orders/{id}/track."
        />
      )}
    </div>
  );
}
