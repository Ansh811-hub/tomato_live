import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useSearchParams } from 'react-router-dom';
import { AlertTriangle, ClipboardList, RefreshCw, Search } from 'lucide-react';
import type { OrderStatus } from '../../api/types';
import { ApiError } from '../../api/client';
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

export function RestaurantOrdersPage() {
  const [searchParams, setSearchParams] = useSearchParams();
  const initialParam = searchParams.get('orderId') ?? '';
  const initialOrderId = isValidUuid(initialParam) ? initialParam.trim() : '';

  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [selectedOrderId, setSelectedOrderId] = useState(initialOrderId);
  const [lookupInput, setLookupInput] = useState(initialOrderId);
  const [lookupError, setLookupError] = useState<string | null>(null);
  const [pendingStatus, setPendingStatus] = useState<OrderStatus | null>(null);

  const ordersQuery = useQuery({
    queryKey: ['orders', 'restaurant', 25],
    queryFn: ({ signal }) => orderService.listOrders(25, signal),
    refetchInterval: 10_000,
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
    refetchInterval: 10_000,
  });

  const refreshSelected = () => {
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
      setPendingStatus(null);
      notify({
        title: `Order marked ${statusLabel(updated.status)}`,
        description: `Order ${updated.id.slice(0, 8)} updated successfully.`,
      });
      void queryClient.invalidateQueries({ queryKey: ['orders', 'restaurant'] });
      void queryClient.invalidateQueries({ queryKey: ['order', updated.id] });
      void queryClient.invalidateQueries({ queryKey: ['tracking-snapshot', updated.id] });
    },
    onError: (err) => {
      if (err instanceof ApiError && err.status === 409) {
        // Optimistic-lock or state conflict: prompt user with fresh server state.
        setPendingStatus(null);
      }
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
  const isUnpaid = paymentStatus !== null && paymentStatus !== 'PAID';
  const allowedActions = selectedOrder
    ? getAllowedTransitionsForRole(selectedOrder.status, 'RESTAURANT')
    : [];

  return (
    <div className="space-y-8">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-fg">Order management</h1>
          <p className="text-sm text-fg-muted">
            Accept incoming orders, mark prepared orders ready for dispatch, or cancel before READY.
          </p>
        </div>
        <Button variant="outline" size="sm" onClick={refreshSelected}>
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          Refresh
        </Button>
      </div>

      <div className="grid grid-cols-1 gap-6 xl:grid-cols-12">
        <Card className="xl:col-span-6">
          <CardHeader>
            <CardTitle className="text-base">Incoming orders &amp; lookup</CardTitle>
            <CardDescription>Select a ticket below or look up an order UUID.</CardDescription>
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
                description="Incoming orders assigned to your restaurant account appear here."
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
              title="Select an order"
              description="Choose an order from the list or paste an order UUID to manage its status and payment state."
            />
          ) : (
            <Card>
              <CardHeader className="flex flex-wrap items-start justify-between gap-3">
                <div className="space-y-1">
                  <CardTitle className="text-base">Ticket detail</CardTitle>
                  <CardDescription>
                    <CopyIdButton value={selectedOrderId} compact={false} />
                  </CardDescription>
                </div>
                <Button variant="ghost" size="sm" onClick={refreshSelected}>
                  <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                  Refresh
                </Button>
              </CardHeader>
              <CardContent className="space-y-5">
                {selectedOrderQuery.isLoading && <Skeleton className="h-32 w-full" />}
                {selectedOrderQuery.error && (
                  <ErrorBanner
                    error={selectedOrderQuery.error}
                    onRetry={() => void selectedOrderQuery.refetch()}
                  />
                )}
                {transitionMutation.error && (
                  <ErrorBanner error={transitionMutation.error} onRetry={refreshSelected} />
                )}

                {selectedOrder && (
                  <>
                    <div className="flex flex-wrap items-center gap-2">
                      <OrderStatusBadge status={selectedOrder.status} />
                      {paymentStatus ? (
                        <Badge variant={paymentStatus === 'PAID' ? 'solid' : 'outline'}>
                          Payment: {paymentStatus}
                        </Badge>
                      ) : (
                        <Badge variant="subtle">Checking payment…</Badge>
                      )}
                    </div>

                    <OrderTimeline status={selectedOrder.status} />

                    {isUnpaid && selectedOrder.status === 'ACCEPTED' && (
                      <div
                        role="alert"
                        className="flex items-start gap-2.5 rounded-lg border border-fg/30 bg-surface-subtle p-3 text-xs text-fg"
                      >
                        <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0" aria-hidden="true" />
                        <p>
                          <span className="font-semibold">Payment is {paymentStatus}.</span> Marking
                          this order READY will not initiate rider dispatch until a verified payment
                          webhook marks it PAID.
                        </p>
                      </div>
                    )}

                    <dl className="grid grid-cols-1 gap-3 rounded-lg border border-border bg-surface-subtle/50 p-4 text-sm sm:grid-cols-2">
                      <div>
                        <dt className="text-xs text-fg-muted">Total</dt>
                        <dd className="mt-0.5 font-medium">{formatCurrency(selectedOrder.total)}</dd>
                      </div>
                      <div>
                        <dt className="text-xs text-fg-muted">Delivery address</dt>
                        <dd className="mt-0.5">{selectedOrder.deliveryAddress}</dd>
                      </div>
                      <div>
                        <dt className="text-xs text-fg-muted">Customer ID</dt>
                        <dd className="mt-0.5">
                          <CopyIdButton value={selectedOrder.customerId} />
                        </dd>
                      </div>
                      <div>
                        <dt className="text-xs text-fg-muted">Assigned rider</dt>
                        <dd className="mt-0.5">
                          {selectedOrder.riderId ? (
                            <CopyIdButton value={selectedOrder.riderId} />
                          ) : (
                            <span className="text-xs text-fg-muted">Unassigned</span>
                          )}
                        </dd>
                      </div>
                    </dl>

                    <div className="space-y-2">
                      <p className="text-xs font-medium text-fg-muted">Allowed actions</p>
                      {allowedActions.length === 0 ? (
                        <p className="text-xs text-fg-muted">
                          No restaurant status transitions remain from {selectedOrder.status}.
                          {selectedOrder.status === 'READY' &&
                            ' Cancellation is disabled after READY.'}
                        </p>
                      ) : (
                        <div className="flex flex-wrap gap-2">
                          {allowedActions.map((target) => (
                            <Button
                              key={target}
                              variant={target === 'CANCELLED' ? 'outline' : 'primary'}
                              size="sm"
                              isLoading={
                                transitionMutation.isPending &&
                                transitionMutation.variables?.status === target
                              }
                              onClick={() => {
                                if (target === 'CANCELLED' || (target === 'READY' && isUnpaid)) {
                                  setPendingStatus(target);
                                } else {
                                  transitionMutation.mutate({
                                    orderId: selectedOrder.id,
                                    status: target,
                                  });
                                }
                              }}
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
        open={pendingStatus !== null && selectedOrder !== undefined}
        onClose={() => setPendingStatus(null)}
        title={
          pendingStatus === 'CANCELLED'
            ? 'Cancel order?'
            : 'Mark unpaid order as READY?'
        }
        description={
          pendingStatus === 'CANCELLED'
            ? 'Cancelling stops preparation and releases any pending dispatch work.'
            : `This order's payment status is ${paymentStatus ?? 'UNPAID'}. Rider dispatch will stay blocked until payment succeeds.`
        }
      >
        <div className="flex justify-end gap-2">
          <Button variant="outline" onClick={() => setPendingStatus(null)}>
            Go back
          </Button>
          <Button
            variant="primary"
            isLoading={transitionMutation.isPending}
            onClick={() => {
              if (selectedOrder && pendingStatus) {
                transitionMutation.mutate({ orderId: selectedOrder.id, status: pendingStatus });
              }
            }}
          >
            Confirm {pendingStatus ? statusLabel(pendingStatus) : ''}
          </Button>
        </div>
      </Dialog>
    </div>
  );
}
