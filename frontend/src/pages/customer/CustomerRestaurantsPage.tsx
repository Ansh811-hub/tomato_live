import { useMemo, useState, type FormEvent } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { MapPin, Minus, Plus, ShoppingBag, Store, Trash2 } from 'lucide-react';
import { useAuth } from '../../auth/authContext';
import { catalogService, type MenuItemDto, type RestaurantDto } from '../../services/catalogService';
import { orderService } from '../../services/orderService';
import { paymentService } from '../../services/paymentService';
import { formatCurrency, generateIdempotencyKey } from '../../utils/format';
import { Badge } from '../../components/Badge';
import { Button } from '../../components/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/Card';
import { EmptyState } from '../../components/EmptyState';
import { ErrorBanner } from '../../components/ErrorBanner';
import { Input } from '../../components/Input';
import { Skeleton } from '../../components/Skeleton';
import { useToast } from '../../components/toastContext';

interface CartEntry {
  item: MenuItemDto;
  quantity: number;
}

export function CustomerRestaurantsPage() {
  const { user } = useAuth();
  const { notify } = useToast();
  const navigate = useNavigate();
  const queryClient = useQueryClient();

  const [selectedRestaurant, setSelectedRestaurant] = useState<RestaurantDto | null>(null);
  const [cart, setCart] = useState<Record<string, CartEntry>>({});
  const [deliveryAddress, setDeliveryAddress] = useState('');
  const [addressError, setAddressError] = useState<string | null>(null);
  const [orderKey, setOrderKey] = useState(() => generateIdempotencyKey('order'));
  const [paymentKey, setPaymentKey] = useState(() => generateIdempotencyKey('pay'));

  const restaurantsQuery = useQuery({
    queryKey: ['restaurants'],
    queryFn: ({ signal }) => catalogService.listRestaurants(signal),
  });

  const menuQuery = useQuery({
    queryKey: ['restaurant-menu', selectedRestaurant?.id],
    queryFn: ({ signal }) => catalogService.getMenu(selectedRestaurant!.id, signal),
    enabled: selectedRestaurant !== null,
  });

  const cartEntries = useMemo(() => Object.values(cart), [cart]);
  const cartTotal = useMemo(
    () => cartEntries.reduce((sum, entry) => sum + entry.item.price * entry.quantity, 0),
    [cartEntries],
  );

  const selectRestaurant = (restaurant: RestaurantDto) => {
    if (selectedRestaurant?.id !== restaurant.id) {
      setSelectedRestaurant(restaurant);
      setCart({});
      setOrderKey(generateIdempotencyKey('order'));
      setPaymentKey(generateIdempotencyKey('pay'));
    }
  };

  const adjustQuantity = (item: MenuItemDto, delta: number) => {
    setCart((prev) => {
      const existing = prev[item.id];
      const nextQty = (existing?.quantity ?? 0) + delta;
      if (nextQty <= 0) {
        const next = { ...prev };
        delete next[item.id];
        return next;
      }
      return {
        ...prev,
        [item.id]: { item, quantity: nextQty },
      };
    });
  };

  const checkoutMutation = useMutation({
    mutationFn: async () => {
      if (!user || !selectedRestaurant) {
        throw new Error('Select a restaurant and sign in before checking out.');
      }
      const order = await orderService.createOrder(
        {
          customerId: user.id,
          restaurantId: selectedRestaurant.id,
          total: Number(cartTotal.toFixed(2)),
          deliveryAddress: deliveryAddress.trim(),
          pickupLatitude: selectedRestaurant.latitude,
          pickupLongitude: selectedRestaurant.longitude,
        },
        orderKey,
      );
      const payment = await paymentService.createPayment(
        { orderId: order.id, currency: 'INR' },
        paymentKey,
      );
      return { order, payment };
    },
    onSuccess: ({ order, payment }) => {
      notify({
        title: 'Order placed & payment initiated',
        description: `Order ${order.id.slice(0, 8)} is PLACED. Payment status: ${payment.status} (mock provider).`,
      });
      setCart({});
      setOrderKey(generateIdempotencyKey('order'));
      setPaymentKey(generateIdempotencyKey('pay'));
      void queryClient.invalidateQueries({ queryKey: ['orders', 'customer'] });
      navigate(`/customer/tracking?orderId=${order.id}`);
    },
  });

  const handleCheckout = (event: FormEvent<HTMLFormElement>) => {
    event.preventDefault();
    if (!deliveryAddress.trim()) {
      setAddressError('Enter a delivery address to place your order.');
      return;
    }
    if (cartEntries.length === 0) {
      return;
    }
    setAddressError(null);
    checkoutMutation.mutate();
  };

  return (
    <div className="space-y-8">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-fg">Restaurants &amp; menu</h1>
        <p className="text-sm text-fg-muted">
          Browse real catalog listings from PostgreSQL, build your cart, and check out with an idempotent order and mock payment intent.
        </p>
      </div>

      {restaurantsQuery.error && (
        <ErrorBanner error={restaurantsQuery.error} onRetry={() => void restaurantsQuery.refetch()} />
      )}

      {/* Restaurant discovery grid */}
      <section className="space-y-3">
        <h2 className="text-sm font-semibold text-fg">Open restaurants</h2>
        {restaurantsQuery.isLoading && (
          <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
            <Skeleton className="h-32 w-full" />
            <Skeleton className="h-32 w-full" />
            <Skeleton className="h-32 w-full" />
          </div>
        )}
        {!restaurantsQuery.isLoading && (restaurantsQuery.data?.length ?? 0) === 0 && (
          <EmptyState
            icon={<Store className="h-5 w-5" aria-hidden="true" />}
            title="No restaurants available"
            description="Open restaurant listings seeded in PostgreSQL will appear here."
          />
        )}
        <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
          {restaurantsQuery.data?.map((r) => {
            const active = selectedRestaurant?.id === r.id;
            return (
              <button
                key={r.id}
                type="button"
                onClick={() => selectRestaurant(r)}
                className={`rounded-lg border p-5 text-left transition-colors ${
                  active
                    ? 'border-fg bg-surface-subtle'
                    : 'border-border bg-surface hover:border-fg-muted'
                }`}
              >
                <div className="flex items-start justify-between gap-2">
                  <h3 className="font-semibold text-fg">{r.name}</h3>
                  <Badge variant={active ? 'solid' : 'outline'}>{r.cuisine}</Badge>
                </div>
                {r.description && (
                  <p className="mt-2 line-clamp-2 text-xs text-fg-muted">{r.description}</p>
                )}
                <p className="mt-3 flex items-center gap-1 text-xs text-fg-muted">
                  <MapPin className="h-3 w-3 shrink-0" aria-hidden="true" />
                  {r.address}
                </p>
              </button>
            );
          })}
        </div>
      </section>

      {/* Menu + Cart */}
      {selectedRestaurant && (
        <div className="grid grid-cols-1 gap-6 xl:grid-cols-12">
          <div className="space-y-4 xl:col-span-8">
            <div className="flex items-center justify-between gap-2">
              <h2 className="text-lg font-semibold tracking-tight text-fg">
                {selectedRestaurant.name} — Menu
              </h2>
              <Badge variant="subtle">{selectedRestaurant.cuisine}</Badge>
            </div>

            {menuQuery.isLoading && <Skeleton className="h-48 w-full" />}
            {menuQuery.error && (
              <ErrorBanner error={menuQuery.error} onRetry={() => void menuQuery.refetch()} />
            )}

            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              {menuQuery.data?.map((item) => {
                const qty = cart[item.id]?.quantity ?? 0;
                return (
                  <Card key={item.id}>
                    <CardContent className="flex h-full flex-col justify-between gap-4 p-4">
                      <div className="space-y-1">
                        <div className="flex items-start justify-between gap-2">
                          <h3 className="text-sm font-semibold text-fg">{item.name}</h3>
                          <span className="shrink-0 text-sm font-medium text-fg">
                            {formatCurrency(item.price)}
                          </span>
                        </div>
                        <p className="text-[11px] uppercase tracking-wider text-fg-muted">
                          {item.category}
                        </p>
                        {item.description && (
                          <p className="text-xs text-fg-muted">{item.description}</p>
                        )}
                      </div>

                      <div className="flex items-center justify-end">
                        {qty === 0 ? (
                          <Button
                            variant="outline"
                            size="sm"
                            onClick={() => adjustQuantity(item, 1)}
                          >
                            <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                            Add
                          </Button>
                        ) : (
                          <div className="flex items-center gap-2">
                            <Button
                              variant="outline"
                              size="sm"
                              aria-label={`Remove one ${item.name}`}
                              onClick={() => adjustQuantity(item, -1)}
                            >
                              <Minus className="h-3.5 w-3.5" aria-hidden="true" />
                            </Button>
                            <span className="w-6 text-center text-sm font-semibold text-fg">
                              {qty}
                            </span>
                            <Button
                              variant="primary"
                              size="sm"
                              aria-label={`Add one more ${item.name}`}
                              onClick={() => adjustQuantity(item, 1)}
                            >
                              <Plus className="h-3.5 w-3.5" aria-hidden="true" />
                            </Button>
                          </div>
                        )}
                      </div>
                    </CardContent>
                  </Card>
                );
              })}
            </div>
          </div>

          {/* Cart & Checkout */}
          <Card className="xl:col-span-4 xl:self-start">
            <CardHeader>
              <CardTitle className="flex items-center gap-2 text-base">
                <ShoppingBag className="h-4 w-4" aria-hidden="true" />
                Cart ({cartEntries.reduce((s, e) => s + e.quantity, 0)})
              </CardTitle>
              <CardDescription>
                Checkout creates an order and a PENDING mock payment intent.
              </CardDescription>
            </CardHeader>
            <CardContent className="space-y-4">
              {checkoutMutation.error && <ErrorBanner error={checkoutMutation.error} />}

              {cartEntries.length === 0 ? (
                <p className="rounded-md border border-dashed border-border px-4 py-6 text-center text-xs text-fg-muted">
                  Add items from the menu to start your order.
                </p>
              ) : (
                <div className="space-y-2.5">
                  {cartEntries.map(({ item, quantity }) => (
                    <div
                      key={item.id}
                      className="flex items-center justify-between gap-2 border-b border-border pb-2 text-xs"
                    >
                      <div className="min-w-0 flex-1">
                        <p className="truncate font-medium text-fg">{item.name}</p>
                        <p className="text-fg-muted">
                          {quantity} × {formatCurrency(item.price)}
                        </p>
                      </div>
                      <span className="font-medium text-fg">
                        {formatCurrency(item.price * quantity)}
                      </span>
                      <button
                        type="button"
                        onClick={() => adjustQuantity(item, -quantity)}
                        aria-label={`Remove ${item.name}`}
                        className="rounded p-1 text-fg-muted hover:bg-surface-subtle hover:text-fg"
                      >
                        <Trash2 className="h-3.5 w-3.5" aria-hidden="true" />
                      </button>
                    </div>
                  ))}
                  <div className="flex items-center justify-between pt-1 text-sm font-semibold text-fg">
                    <span>Total</span>
                    <span>{formatCurrency(cartTotal)}</span>
                  </div>
                </div>
              )}

              <form onSubmit={handleCheckout} className="space-y-3" noValidate>
                <Input
                  label="Delivery address"
                  placeholder="Sector 62, Noida"
                  maxLength={500}
                  value={deliveryAddress}
                  onChange={(e) => setDeliveryAddress(e.target.value)}
                  error={addressError ?? undefined}
                  required
                />

                <p className="rounded border border-border bg-surface-subtle px-2.5 py-1.5 font-mono text-[10px] text-fg-muted truncate">
                  Idempotency-Key: {orderKey}
                </p>

                <Button
                  type="submit"
                  className="w-full"
                  disabled={cartEntries.length === 0}
                  isLoading={checkoutMutation.isPending}
                >
                  Place order &amp; pay (mock)
                </Button>
                <p className="text-[11px] text-fg-muted">
                  Mock payment gateway — order payment stays PENDING until verified by the HMAC-signed backend webhook.
                </p>
              </form>
            </CardContent>
          </Card>
        </div>
      )}
    </div>
  );
}
