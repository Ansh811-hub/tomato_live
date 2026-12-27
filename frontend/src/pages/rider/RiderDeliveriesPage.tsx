import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { Navigation, RefreshCw, Search } from 'lucide-react';
import type { OrderStatus } from '../../api/types';
import { orderService } from '../../services/orderService';
import { formatCurrency, formatDateTime, isValidUuid } from '../../utils/format';
import {
  getAllowedTransitionsForRole,
  statusLabel,
  transitionActionLabel,
} from '../../utils/orderTransitions';
import { Button } from '../../components/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/Card';
import { CopyIdButton } from '../../components/CopyIdButton';
import { Dialog } from '../../components/Dialog';
import { EmptyState } from '../../components/EmptyState';
import { ErrorBanner } from '../../components/ErrorBanner';
import { Input } from '../../components/Input';
import { OrderStatusBadge } from '../../components/OrderStatusBadge';
import { OrderTimeline } from '../../components/OrderTimeline';
import { Skeleton } from '../../components/Skeleton';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '../../components/Table';
import { useToast } from '../../components/toastContext';

export function RiderDeliveriesPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const initialParam = searchParams.get('orderId') ?? '';
  const initialValid = isValidUuid(initialParam) ? initialParam.trim() : '';

  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [selectedOrderId, setSelectedOrderId] = useState(initialValid);
  const [lookupInput, setLookupInput] = useState(initialValid);
  const [lookupError, setLookupError] = useState<string | null>(null);
  const [confirmTarget, setConfirmTarget] = useState<OrderStatus | null>(null);

  const ordersQuery = useQuery({
    queryKey: ['orders', 'rider', 25],
    queryFn: ({ signal }) => orderService.listOrders(25, signal),
    refetchInterval: 10_000,
  });

  const selectedOrderQuery = useQuery({
    queryKey: ['order', selectedOrderId],
    queryFn: ({ signal }) => orderService.getOrderById(selectedOrderId, signal),
    enabled: selectedOrderId.length > 0,
  });

  const refreshAll = () => {
    void ordersQuery.refetch();
    if (selectedOrderId) {
      void selectedOrderQuery.refetch();
    }
  };

  const transitionMutation = useMutation({
    mutationFn: ({ orderId, status }: { orderId: string; status: OrderStatus }) =>
      orderService.updateOrderStatus(orderId, status),
    onSuccess: (updated) => {
      setConfirmTarget(null);
      notify({
        title: `Marked ${statusLabel(updated.status)}`,
        description: `Order ${updated.id.slice(0, 8)} updated.`,
      });
      void queryClient.invalidateQueries({ queryKey: ['orders', 'rider'] });
      void queryClient.invalidateQueries({ queryKey: ['order', updated.id] });
    },
    onError: () => {
      setConfirmTarget(null);
    },
  });

  const selectOrder = (orderId: string) => {
    setSelectedOrderId(orderId);
    setLookupInput(orderId);
    setLookupError(null);
    transitionMutation.reset();
    setSearchParams({ orderId }, { replace: true });
  };

  const handleLookup = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = lookupInput.trim();
    if (!isValidUuid(trimmed)) {
      setLookupError('Enter a valid order UUID.');
      return;
    }
    selectOrder(trimmed);
  };

  const selectedOrder = selectedOrderQuery.data;
  const allowedActions = selectedOrder
    ? getAllowedTransitionsForRole(selectedOrder.status, 'RIDER')
    : [];

  return (
    <div className="space-y-6">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-fg">Deliveries</h1>
          <p className="text-sm text-fg-muted">
            Orders assigned to you. Advance status from READY to PICKED_UP and DELIVERED.
          </p>
        </div>
        <Button variant="outline" size="sm" onClick={refreshAll}>
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          Refresh
        </Button>
      </div>

      <div className="grid grid-cols-1 gap-6 xl:grid-cols-12">
        <Card className="xl:col-span-6">
          <CardHeader>
            <CardTitle className="text-base">Assigned orders</CardTitle>
            <CardDescription>Select a delivery or look up an order UUID.</CardDescription>
          </CardHeader>
          <CardContent className="space-y-4">
            <form onSubmit={handleLookup} className="flex flex-col gap-2 sm:flex-row sm:items-start">
              <div className="flex-1">
                <Input
                  label="Order ID"
                  placeholder="00000000-0000-0000-0000-000000000000"
                  value={lookupInput}
                  onChange={(e) => setLookupInput(e.target.value)}
                  error={lookupError ?? undefined}
                />
              </div>
              <Button type="submit" variant="outline" className="sm:mt-6">
                <Search className="h-4 w-4" aria-hidden="true" />
                Inspect
              </Button>
            </form>

            {ordersQuery.isLoading && <Skeleton className="h-36 w-full" />}
            {ordersQuery.error && (
              <ErrorBanner error={ordersQuery.error} onRetry={() => void ordersQuery.refetch()} />
            )}
            {!ordersQuery.isLoading && (ordersQuery.data?.length ?? 0) === 0 && (
              <EmptyState
                icon={<Navigation className="h-5 w-5" aria-hidden="true" />}
                title="No assigned deliveries"
                description="Accept a dispatch offer to see your active delivery here."
              />
            )}
            {(ordersQuery.data?.length ?? 0) > 0 && (
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>Order</TableHead>
                    <TableHead>Status</TableHead>
                    <TableHead>Total</TableHead>
                    <TableHead className="text-right">Action</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  {ordersQuery.data?.map((order) => (
                    <TableRow
                      key={order.id}
                      className={selectedOrderId === order.id ? 'bg-surface-subtle' : undefined}
                    >
                      <TableCell>
                        <CopyIdButton value={order.id} />
                      </TableCell>
                      <TableCell>
                        <OrderStatusBadge status={order.status} />
                      </TableCell>
                      <TableCell className="font-medium">{formatCurrency(order.total)}</TableCell>
                      <TableCell className="text-right">
                        <Button
                          variant={selectedOrderId === order.id ? 'primary' : 'ghost'}
                          size="sm"
                          onClick={() => selectOrder(order.id)}
                        >
                          Open
                        </Button>
                      </TableCell>
                    </TableRow>
                  ))}
                </TableBody>
              </Table>
            )}
          </CardContent>
        </Card>

        <div className="xl:col-span-6">
          {!selectedOrderId ? (
            <EmptyState
              icon={<Navigation className="h-5 w-5" aria-hidden="true" />}
              title="No delivery selected"
              description="Choose an assigned order to update its pickup or delivery state."
            />
          ) : (
            <Card>
              <CardHeader>
                <CardTitle className="text-base">Delivery detail</CardTitle>
                <CardDescription>
                  <CopyIdButton value={selectedOrderId} compact={false} />
                </CardDescription>
              </CardHeader>
              <CardContent className="space-y-5">
                {selectedOrderQuery.isLoading && <Skeleton className="h-32 w-full" />}
                {selectedOrderQuery.error && (
                  <ErrorBanner error={selectedOrderQuery.error} onRetry={refreshAll} />
                )}
                {transitionMutation.error && (
                  <ErrorBanner error={transitionMutation.error} onRetry={refreshAll} />
                )}

                {selectedOrder && (
                  <>
                    <OrderStatusBadge status={selectedOrder.status} />
                    <OrderTimeline status={selectedOrder.status} />

                    <dl className="grid grid-cols-1 gap-3 rounded-lg border border-border bg-surface-subtle/50 p-4 text-sm sm:grid-cols-2">
                      <div className="sm:col-span-2">
                        <dt className="text-xs text-fg-muted">Delivery address</dt>
                        <dd className="mt-0.5 font-medium">{selectedOrder.deliveryAddress}</dd>
                      </div>
                      <div>
                        <dt className="text-xs text-fg-muted">Total</dt>
                        <dd className="mt-0.5 font-medium">{formatCurrency(selectedOrder.total)}</dd>
                      </div>
                      <div>
                        <dt className="text-xs text-fg-muted">Updated</dt>
                        <dd className="mt-0.5 text-xs">{formatDateTime(selectedOrder.updatedAt)}</dd>
                      </div>
                    </dl>

                    {allowedActions.length === 0 ? (
                      <p className="text-xs text-fg-muted">
                        No rider transitions remain from {selectedOrder.status}.
                      </p>
                    ) : (
                      <div className="flex flex-wrap gap-2">
                        {allowedActions.map((target) => (
                          <Button
                            key={target}
                            variant="primary"
                            size="md"
                            className="w-full sm:w-auto"
                            onClick={() => setConfirmTarget(target)}
                          >
                            {transitionActionLabel(target)}
                          </Button>
                        ))}
                      </div>
                    )}
                  </>
                )}
              </CardContent>
            </Card>
          )}
        </div>
      </div>

      <Dialog
        open={confirmTarget !== null && selectedOrder !== undefined}
        onClose={() => setConfirmTarget(null)}
        title={`Confirm ${confirmTarget ? statusLabel(confirmTarget) : ''}?`}
        description={
          confirmTarget === 'DELIVERED'
            ? 'Completing delivery releases your rider capacity immediately.'
            : 'Marks this order as picked up from the restaurant.'
        }
      >
        <div className="flex justify-end gap-2">
          <Button variant="outline" onClick={() => setConfirmTarget(null)}>
            Cancel
          </Button>
          <Button
            variant="primary"
            isLoading={transitionMutation.isPending}
            onClick={() => {
              if (selectedOrder && confirmTarget) {
                transitionMutation.mutate({ orderId: selectedOrder.id, status: confirmTarget });
              }
            }}
          >
            Confirm
          </Button>
        </div>
      </Dialog>
    </div>
  );
}
