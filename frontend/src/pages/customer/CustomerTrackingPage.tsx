import { useState, type FormEvent } from 'react';
import { useQuery } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { MapPin, Search } from 'lucide-react';
import { orderService } from '../../services/orderService';
import { isValidUuid, shortId } from '../../utils/format';
import { Button } from '../../components/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/Card';
import { EmptyState } from '../../components/EmptyState';
import { Input } from '../../components/Input';
import { OrderTrackingPanel } from '../../components/OrderTrackingPanel';

export function CustomerTrackingPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const initialId = searchParams.get('orderId') ?? '';
  const [inputId, setInputId] = useState(initialId);
  const [activeOrderId, setActiveOrderId] = useState(
    initialId && isValidUuid(initialId) ? initialId : '',
  );
  const [validationError, setValidationError] = useState<string | null>(null);

  const ordersQuery = useQuery({
    queryKey: ['orders', 'customer', 10],
    queryFn: ({ signal }) => orderService.listOrders(10, signal),
  });

  const handleSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = inputId.trim();
    if (!isValidUuid(trimmed)) {
      setValidationError('Enter a valid order UUID.');
      return;
    }
    setValidationError(null);
    setActiveOrderId(trimmed);
    setSearchParams({ orderId: trimmed });
  };

  return (
    <div className="space-y-6">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-fg">Live tracking</h1>
        <p className="text-sm text-fg-muted">
          Authenticated SSE stream with automatic snapshot recovery on reconnect.
        </p>
      </div>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">Select an order</CardTitle>
          <CardDescription>Pick from your recent orders or enter any order UUID you own.</CardDescription>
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
              Track
            </Button>
          </form>

          {(ordersQuery.data?.length ?? 0) > 0 && (
            <div className="flex flex-wrap gap-2">
              {ordersQuery.data?.map((order) => (
                <Button
                  key={order.id}
                  variant={activeOrderId === order.id ? 'primary' : 'outline'}
                  size="sm"
                  onClick={() => {
                    setInputId(order.id);
                    setActiveOrderId(order.id);
                    setSearchParams({ orderId: order.id });
                  }}
                >
                  {shortId(order.id)} · {order.status}
                </Button>
              ))}
            </div>
          )}
        </CardContent>
      </Card>

      {activeOrderId ? (
        <OrderTrackingPanel key={activeOrderId} orderId={activeOrderId} />
      ) : (
        <EmptyState
          icon={<MapPin className="h-5 w-5" aria-hidden="true" />}
          title="No order selected"
          description="Select one of your orders above or enter an order UUID to open the live stream."
        />
      )}
    </div>
  );
}
