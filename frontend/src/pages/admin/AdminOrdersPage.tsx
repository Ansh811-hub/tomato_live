import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link, useSearchParams } from 'react-router-dom';
import { ClipboardList, MapPin, RefreshCw, Search } from 'lucide-react';
import type { OrderStatus } from '../../api/types';
import { orderService } from '../../services/orderService';
import { getOrderTrackingSnapshot } from '../../services/trackingService';
import { formatCurrency, formatDateTime, isValidUuid } from '../../utils/format';
import {
  getAllowedTransitionsForRole,
  statusLabel,
  transitionActionLabel,
} from '../../utils/orderTransitions';
import { Badge } from '../../components/Badge';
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

export function AdminOrdersPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const initialParam = searchParams.get('orderId') ?? '';
  const initialOrderId = isValidUuid(initialParam) ? initialParam.trim() : '';

  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [selectedOrderId, setSelectedOrderId] = useState(initialOrderId);
  const [lookupInput, setLookupInput] = useState(initialOrderId);
  const [lookupError, setLookupError] = useState<string | null>(null);
  const [confirmTarget, setConfirmTarget] = useState<OrderStatus | null>(null);

  const ordersQuery = useQuery({
    queryKey: ['orders', 'admin', 50],
    queryFn: ({ signal }) => orderService.listOrders(50, signal),
  });

  const selectedOrderQuery = useQuery({
    queryKey: ['order', selectedOrderId],
    queryFn: ({ signal }) => orderService.getOrderById(selectedOrderId, signal),
    enabled: selectedOrderId.length > 0,
  });

  const trackingSnapQuery = useQuery({
    queryKey: ['tracking-snapshot', selectedOrderId],
    queryFn: ({ signal }) => getOrderTrackingSnapshot(selectedOrderId, signal),
    enabled: selectedOrderId.length > 0,
  });

  const refreshAll = () => {
    void ordersQuery.refetch();
    if (selectedOrderId) {
      void selectedOrderQuery.refetch();
      void trackingSnapQuery.refetch();
    }
  };

  const transitionMutation = useMutation({
    mutationFn: ({ orderId, status }: { orderId: string; status: OrderStatus }) =>
      orderService.updateOrderStatus(orderId, status),
    onSuccess: (updated) => {
      setConfirmTarget(null);
      notify({
        title: `Status updated to ${statusLabel(updated.status)}`,
        description: `Admin override applied to order ${updated.id.slice(0, 8)}.`,
      });
      void queryClient.invalidateQueries({ queryKey: ['orders', 'admin'] });
      void queryClient.invalidateQueries({ queryKey: ['order', updated.id] });
      void queryClient.invalidateQueries({ queryKey: ['tracking-snapshot', updated.id] });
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
  const paymentStatus = trackingSnapQuery.data?.paymentStatus ?? null;
  const allowedActions = selectedOrder
    ? getAllowedTransitionsForRole(selectedOrder.status, 'ADMIN')
    : [];

  return (
    <div className="space-y-8">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-fg">Order inspector</h1>
          <p className="text-sm text-fg-muted">
            Inspect any platform order and apply state-machine-validated administrative transitions.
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
            <CardTitle className="text-base">Platform orders</CardTitle>
            <CardDescription>Up to 50 recent orders, or look up directly by UUID.</CardDescription>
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

            {ordersQuery.isLoading && <Skeleton className="h-40 w-full" />}
            {ordersQuery.error && (
              <ErrorBanner error={ordersQuery.error} onRetry={() => void ordersQuery.refetch()} />
            )}
            {!ordersQuery.isLoading && (ordersQuery.data?.length ?? 0) === 0 && (
              <EmptyState
                icon={<ClipboardList className="h-5 w-5" aria-hidden="true" />}
                title="No orders found"
                description="Platform orders will appear here once created."
              />
            )}
            {(ordersQuery.data?.length ?? 0) > 0 && (
              <Table>
                <TableHeader>
                  <TableRow>
                    <TableHead>Order</TableHead>
                    <TableHead>Status</TableHead>
                    <TableHead>Total</TableHead>
                    <TableHead>Created</TableHead>
                    <TableHead className="text-right">View</TableHead>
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
                      <TableCell className="text-xs text-fg-muted">
                        {formatDateTime(order.createdAt)}
                      </TableCell>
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
              icon={<ClipboardList className="h-5 w-5" aria-hidden="true" />}
              title="No order selected"
              description="Select an order on the left or look up a UUID to inspect details and apply overrides."
            />
          ) : (
            <Card>
              <CardHeader className="flex flex-wrap items-start justify-between gap-3">
                <div className="space-y-1">
                  <CardTitle className="text-base">Order detail</CardTitle>
                  <CardDescription>
                    <CopyIdButton value={selectedOrderId} compact={false} />
                  </CardDescription>
                </div>
                <Link to={`/admin/tracking?orderId=${selectedOrderId}`}>
                  <Button variant="outline" size="sm">
                    <MapPin className="h-3.5 w-3.5" aria-hidden="true" />
                    Track live
                  </Button>
                </Link>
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
                    <div className="flex flex-wrap items-center gap-2">
                      <OrderStatusBadge status={selectedOrder.status} />
                      {paymentStatus && (
                        <Badge variant={paymentStatus === 'PAID' ? 'solid' : 'outline'}>
                          Payment: {paymentStatus}
                        </Badge>
                      )}
                    </div>

                    <OrderTimeline status={selectedOrder.status} />

                    <dl className="grid grid-cols-1 gap-3 rounded-lg border border-border bg-surface-subtle/50 p-4 text-sm sm:grid-cols-2">
                      <div>
                        <dt className="text-xs text-fg-muted">Customer ID</dt>
                        <dd className="mt-0.5">
                          <CopyIdButton value={selectedOrder.customerId} />
                        </dd>
                      </div>
                      <div>
                        <dt className="text-xs text-fg-muted">Restaurant ID</dt>
                        <dd className="mt-0.5">
                          <CopyIdButton value={selectedOrder.restaurantId} />
                        </dd>
                      </div>
                      <div>
                        <dt className="text-xs text-fg-muted">Rider ID</dt>
                        <dd className="mt-0.5">
                          {selectedOrder.riderId ? (
                            <CopyIdButton value={selectedOrder.riderId} />
                          ) : (
                            <span className="text-xs text-fg-muted">Unassigned</span>
                          )}
                        </dd>
                      </div>
                      <div>
                        <dt className="text-xs text-fg-muted">Total</dt>
                        <dd className="mt-0.5 font-medium">{formatCurrency(selectedOrder.total)}</dd>
                      </div>
                      <div className="sm:col-span-2">
                        <dt className="text-xs text-fg-muted">Delivery address</dt>
                        <dd className="mt-0.5">{selectedOrder.deliveryAddress}</dd>
                      </div>
                      <div>
                        <dt className="text-xs text-fg-muted">Created</dt>
                        <dd className="mt-0.5 text-xs">{formatDateTime(selectedOrder.createdAt)}</dd>
                      </div>
                      <div>
                        <dt className="text-xs text-fg-muted">Updated</dt>
                        <dd className="mt-0.5 text-xs">{formatDateTime(selectedOrder.updatedAt)}</dd>
                      </div>
                    </dl>

                    <div className="space-y-2">
                      <p className="text-xs font-medium text-fg-muted">
                        Administrative status override
                      </p>
                      {allowedActions.length === 0 ? (
                        <p className="text-xs text-fg-muted">
                          {selectedOrder.status} is a terminal state. No further transitions are legal.
                        </p>
                      ) : (
                        <div className="flex flex-wrap gap-2">
                          {allowedActions.map((target) => (
                            <Button
                              key={target}
                              variant={target === 'CANCELLED' ? 'outline' : 'primary'}
                              size="sm"
                              onClick={() => setConfirmTarget(target)}
                            >
                              {transitionActionLabel(target)}
                            </Button>
                          ))}
                        </div>
                      )}
                    </div>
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
        title={`Confirm transition to ${confirmTarget ? statusLabel(confirmTarget) : ''}`}
        description="Administrative overrides are validated by the backend order state machine and optimistic lock."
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
            Apply override
          </Button>
        </div>
      </Dialog>
    </div>
  );
}
