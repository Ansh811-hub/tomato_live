import { useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { CreditCard, MapPin, Package, Plus, RefreshCw, Search, XCircle } from 'lucide-react';
import { useAuth } from '../../auth/authContext';
import type { OrderResponse, PaymentResponse } from '../../api/types';
import { ApiError } from '../../api/client';
import { orderService } from '../../services/orderService';
import { paymentService } from '../../services/paymentService';
import { getOrderTrackingSnapshot } from '../../services/trackingService';
import {
  formatCurrency,
  formatDateTime,
  generateIdempotencyKey,
  isValidUuid,
} from '../../utils/format';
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

export function CustomerOrdersPage() {
  const { user } = useAuth();
  const { notify } = useToast();
  const queryClient = useQueryClient();

  const [selectedOrderId, setSelectedOrderId] = useState<string>('');
  const [lookupInput, setLookupInput] = useState('');
  const [lookupError, setLookupError] = useState<string | null>(null);
  const [cancelTarget, setCancelTarget] = useState<OrderResponse | null>(null);
  const [lastPayment, setLastPayment] = useState<PaymentResponse | null>(null);
  const [paymentKeys, setPaymentKeys] = useState<Record<string, string>>({});

  // Create order form state (preserves Idempotency-Key across retries of the same submission).
  const [restaurantId, setRestaurantId] = useState('');
  const [total, setTotal] = useState('');
  const [deliveryAddress, setDeliveryAddress] = useState('');
  const [pickupLat, setPickupLat] = useState('');
  const [pickupLng, setPickupLng] = useState('');
  const [deliveryLat, setDeliveryLat] = useState('');
  const [deliveryLng, setDeliveryLng] = useState('');
  const [createKey, setCreateKey] = useState(() => generateIdempotencyKey('order'));
  const [formErrors, setFormErrors] = useState<Record<string, string>>({});

  const ordersQuery = useQuery({
    queryKey: ['orders', 'customer', 25],
    queryFn: ({ signal }) => orderService.listOrders(25, signal),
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

  const createOrderMutation = useMutation({
    mutationFn: async () => {
      if (!user) {
        throw new Error('Authentication required.');
      }
      const parsedTotal = Number(total);
      return orderService.createOrder(
        {
          customerId: user.id,
          restaurantId: restaurantId.trim(),
          total: parsedTotal,
          deliveryAddress: deliveryAddress.trim(),
          pickupLatitude: pickupLat.trim() ? Number(pickupLat) : null,
          pickupLongitude: pickupLng.trim() ? Number(pickupLng) : null,
          deliveryLatitude: deliveryLat.trim() ? Number(deliveryLat) : null,
          deliveryLongitude: deliveryLng.trim() ? Number(deliveryLng) : null,
        },
        createKey,
      );
    },
    onSuccess: (created) => {
      notify({ title: 'Order created', description: `Order ${created.id.slice(0, 8)} is PLACED.` });
      setSelectedOrderId(created.id);
      setLastPayment(null);
      setTotal('');
      setDeliveryAddress('');
      setCreateKey(generateIdempotencyKey('order'));
      setFormErrors({});
      void queryClient.invalidateQueries({ queryKey: ['orders', 'customer'] });
    },
    onError: (err) => {
      if (err instanceof ApiError) {
        setFormErrors(err.fieldErrors);
      }
    },
  });

  const payMutation = useMutation({
    mutationFn: (orderId: string) => {
      const key = paymentKeys[orderId] ?? generateIdempotencyKey('pay');
      setPaymentKeys((prev) => ({ ...prev, [orderId]: key }));
      return paymentService.createPayment({ orderId, currency: 'INR' }, key);
    },
    onSuccess: (payment) => {
      setLastPayment(payment);
      notify({
        title: 'Payment intent created',
        description: `Status: ${payment.status} (mock provider — webhook required to mark PAID).`,
      });
      void queryClient.invalidateQueries({ queryKey: ['tracking-snapshot', payment.orderId] });
    },
  });

  const mockConfirmMutation = useMutation({
    mutationFn: (paymentId: string) => paymentService.mockComplete(paymentId),
    onSuccess: (_res, paymentId) => {
      notify({
        title: 'Payment verified via signed webhook',
        description: `Mock payment ${paymentId.slice(0, 8)} completed server-side.`,
      });
      setLastPayment((prev) => (prev && prev.id === paymentId ? { ...prev, status: 'SUCCEEDED' } : prev));
      if (selectedOrderId) {
        void queryClient.invalidateQueries({ queryKey: ['tracking-snapshot', selectedOrderId] });
        void queryClient.invalidateQueries({ queryKey: ['order', selectedOrderId] });
      }
      void queryClient.invalidateQueries({ queryKey: ['orders', 'customer'] });
    },
  });

  const cancelMutation = useMutation({
    mutationFn: (orderId: string) => orderService.updateOrderStatus(orderId, 'CANCELLED'),
    onSuccess: (updated) => {
      setCancelTarget(null);
      notify({ title: 'Order cancelled', description: `Order ${updated.id.slice(0, 8)} cancelled.` });
      void queryClient.invalidateQueries({ queryKey: ['orders', 'customer'] });
      void queryClient.invalidateQueries({ queryKey: ['order', updated.id] });
      void queryClient.invalidateQueries({ queryKey: ['tracking-snapshot', updated.id] });
    },
  });

  const handleCreateSubmit = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const errs: Record<string, string> = {};
    if (!isValidUuid(restaurantId)) {
      errs.restaurantId = 'Enter a valid restaurant UUID.';
    }
    const parsedTotal = Number(total);
    if (!total.trim() || !Number.isFinite(parsedTotal) || parsedTotal < 0.01) {
      errs.total = 'Enter an amount of at least 0.01.';
    }
    if (!deliveryAddress.trim()) {
      errs.deliveryAddress = 'Delivery address is required.';
    }
    if ((pickupLat.trim() === '') !== (pickupLng.trim() === '')) {
      errs.pickupLatitude = 'Provide both pickup latitude and longitude, or leave both blank.';
    }
    if ((deliveryLat.trim() === '') !== (deliveryLng.trim() === '')) {
      errs.deliveryLatitude = 'Provide both delivery latitude and longitude, or leave both blank.';
    }
    if (Object.keys(errs).length > 0) {
      setFormErrors(errs);
      return;
    }
    setFormErrors({});
    createOrderMutation.mutate();
  };

  const handleLookup = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    const trimmed = lookupInput.trim();
    if (!isValidUuid(trimmed)) {
      setLookupError('Enter a valid order UUID.');
      return;
    }
    setLookupError(null);
    setLastPayment(null);
    setSelectedOrderId(trimmed);
  };

  const selectedOrder = selectedOrderQuery.data;
  const paymentStatus = trackingSnapQuery.data?.paymentStatus ?? 'UNPAID';
  const canCancel =
    selectedOrder?.status === 'PLACED' || selectedOrder?.status === 'ACCEPTED';
  const canInitiatePayment =
    selectedOrder &&
    selectedOrder.status !== 'CANCELLED' &&
    selectedOrder.status !== 'DELIVERED' &&
    paymentStatus !== 'PAID' &&
    paymentStatus !== 'PENDING';

  return (
    <div className="space-y-8">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-fg">Orders</h1>
        <p className="text-sm text-fg-muted">
          Create orders, initiate mock payment intents, cancel eligible orders, and inspect history.
        </p>
      </div>

      <div className="grid grid-cols-1 gap-6 xl:grid-cols-12">
        {/* Create order form */}
        <Card className="xl:col-span-5">
          <CardHeader>
            <CardTitle className="text-base">Create order</CardTitle>
            <CardDescription>
              Uses your authenticated customer ID and a stable Idempotency-Key across retries.
              No restaurant catalog exists yet — enter a restaurant UUID.
            </CardDescription>
          </CardHeader>
          <form onSubmit={handleCreateSubmit} noValidate>
            <CardContent className="space-y-4">
              {createOrderMutation.error && <ErrorBanner error={createOrderMutation.error} />}

              <Input
                label="Restaurant ID (UUID)"
                placeholder="00000000-0000-0000-0000-000000000000"
                value={restaurantId}
                onChange={(e) => setRestaurantId(e.target.value)}
                error={formErrors.restaurantId}
                required
              />

              <Input
                label="Order total (INR)"
                type="number"
                step="0.01"
                min="0.01"
                placeholder="499.00"
                value={total}
                onChange={(e) => setTotal(e.target.value)}
                error={formErrors.total}
                required
              />

              <Input
                label="Delivery address"
                maxLength={500}
                placeholder="Sector 62, Noida"
                value={deliveryAddress}
                onChange={(e) => setDeliveryAddress(e.target.value)}
                error={formErrors.deliveryAddress}
                required
              />

              <div className="grid grid-cols-2 gap-3">
                <Input
                  label="Pickup lat (opt.)"
                  type="number"
                  step="any"
                  placeholder="28.6279"
                  value={pickupLat}
                  onChange={(e) => setPickupLat(e.target.value)}
                  error={formErrors.pickupLatitude}
                />
                <Input
                  label="Pickup lng (opt.)"
                  type="number"
                  step="any"
                  placeholder="77.3649"
                  value={pickupLng}
                  onChange={(e) => setPickupLng(e.target.value)}
                />
              </div>

              <div className="grid grid-cols-2 gap-3">
                <Input
                  label="Delivery lat (opt.)"
                  type="number"
                  step="any"
                  placeholder="28.6500"
                  value={deliveryLat}
                  onChange={(e) => setDeliveryLat(e.target.value)}
                  error={formErrors.deliveryLatitude}
                />
                <Input
                  label="Delivery lng (opt.)"
                  type="number"
                  step="any"
                  placeholder="77.3900"
                  value={deliveryLng}
                  onChange={(e) => setDeliveryLng(e.target.value)}
                />
              </div>

              <div className="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border bg-surface-subtle px-3 py-2 text-xs text-fg-muted">
                <span className="truncate font-mono">Key: {createKey}</span>
                <button
                  type="button"
                  onClick={() => setCreateKey(generateIdempotencyKey('order'))}
                  className="font-medium text-fg underline underline-offset-4"
                >
                  New key
                </button>
              </div>

              <Button type="submit" className="w-full" isLoading={createOrderMutation.isPending}>
                <Plus className="h-4 w-4" aria-hidden="true" />
                Place order
              </Button>
            </CardContent>
          </form>
        </Card>

        {/* Order list & lookup */}
        <div className="space-y-6 xl:col-span-7">
          <Card>
            <CardHeader>
              <CardTitle className="text-base">Order history &amp; lookup</CardTitle>
              <CardDescription>Select an order below or look up by UUID.</CardDescription>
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
                  icon={<Package className="h-5 w-5" aria-hidden="true" />}
                  title="No orders found"
                  description="Place an order using the form on the left to populate your history."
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
                            onClick={() => {
                              setLastPayment(null);
                              setSelectedOrderId(order.id);
                            }}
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

          {/* Selected order detail */}
          {selectedOrderId && (
            <Card>
              <CardHeader className="flex flex-wrap items-start justify-between gap-3">
                <div className="space-y-1">
                  <CardTitle className="text-base">Order detail</CardTitle>
                  <CardDescription className="flex items-center gap-2">
                    <CopyIdButton value={selectedOrderId} compact={false} />
                  </CardDescription>
                </div>
                <Button
                  variant="ghost"
                  size="sm"
                  onClick={() => {
                    void selectedOrderQuery.refetch();
                    void trackingSnapQuery.refetch();
                  }}
                >
                  <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                  Refresh
                </Button>
              </CardHeader>
              <CardContent className="space-y-5">
                {selectedOrderQuery.isLoading && <Skeleton className="h-28 w-full" />}
                {selectedOrderQuery.error && <ErrorBanner error={selectedOrderQuery.error} />}
                {payMutation.error && <ErrorBanner error={payMutation.error} />}
                {mockConfirmMutation.error && <ErrorBanner error={mockConfirmMutation.error} />}
                {cancelMutation.error && <ErrorBanner error={cancelMutation.error} />}

                {selectedOrder && (
                  <>
                    <div className="flex flex-wrap items-center gap-2">
                      <OrderStatusBadge status={selectedOrder.status} />
                      <Badge variant={paymentStatus === 'PAID' ? 'solid' : 'outline'}>
                        Payment: {paymentStatus}
                      </Badge>
                    </div>

                    <OrderTimeline status={selectedOrder.status} />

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
                        <dt className="text-xs text-fg-muted">Restaurant ID</dt>
                        <dd className="mt-0.5">
                          <CopyIdButton value={selectedOrder.restaurantId} />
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

                    {lastPayment && lastPayment.orderId === selectedOrder.id && (
                      <div className="space-y-1.5 rounded-lg border border-border bg-surface p-4 text-xs">
                        <div className="flex items-center justify-between gap-2">
                          <span className="font-semibold text-fg">Payment intent created</span>
                          <Badge variant="outline">{lastPayment.status}</Badge>
                        </div>
                        <p className="text-fg-muted">
                          Payment ID: <CopyIdButton value={lastPayment.id} compact={false} />
                        </p>
                        <p className="font-mono text-fg-muted">
                          Ref: {lastPayment.providerReference} ({lastPayment.provider})
                        </p>
                        <p className="text-fg-muted">
                          Mock gateway active — payment is only marked PAID after a verified HMAC webhook.
                        </p>
                        {lastPayment.status === 'PENDING' && (
                          <div className="pt-2">
                            <Button
                              variant="outline"
                              size="sm"
                              isLoading={mockConfirmMutation.isPending}
                              onClick={() => mockConfirmMutation.mutate(lastPayment.id)}
                            >
                              Complete mock payment (server-signed)
                            </Button>
                          </div>
                        )}
                      </div>
                    )}

                    <div className="flex flex-wrap gap-2">
                      <Link to={`/customer/tracking?orderId=${selectedOrder.id}`}>
                        <Button variant="primary" size="sm">
                          <MapPin className="h-3.5 w-3.5" aria-hidden="true" />
                          Live tracking
                        </Button>
                      </Link>
                      {canInitiatePayment && (
                        <Button
                          variant="outline"
                          size="sm"
                          isLoading={payMutation.isPending}
                          onClick={() => payMutation.mutate(selectedOrder.id)}
                        >
                          <CreditCard className="h-3.5 w-3.5" aria-hidden="true" />
                          Pay order (mock)
                        </Button>
                      )}
                      {canCancel && (
                        <Button
                          variant="ghost"
                          size="sm"
                          onClick={() => setCancelTarget(selectedOrder)}
                        >
                          <XCircle className="h-3.5 w-3.5" aria-hidden="true" />
                          Cancel order
                        </Button>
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
        open={cancelTarget !== null}
        onClose={() => setCancelTarget(null)}
        title="Cancel order?"
        description="Cancelling stops dispatch and releases any assigned rider capacity."
      >
        <div className="flex justify-end gap-2">
          <Button variant="outline" onClick={() => setCancelTarget(null)}>
            Keep order
          </Button>
          <Button
            variant="primary"
            isLoading={cancelMutation.isPending}
            onClick={() => cancelTarget && cancelMutation.mutate(cancelTarget.id)}
          >
            Confirm cancel
          </Button>
        </div>
      </Dialog>
    </div>
  );
}
