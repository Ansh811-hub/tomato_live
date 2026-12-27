import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { ArrowRight, Bell, MapPin, Navigation, RefreshCw } from 'lucide-react';
import { useAuth } from '../../auth/authContext';
import { orderService } from '../../services/orderService';
import { riderService } from '../../services/riderService';
import { Button } from '../../components/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/Card';
import { ErrorBanner } from '../../components/ErrorBanner';
import { Skeleton } from '../../components/Skeleton';

export function RiderOverviewPage() {
  const { user } = useAuth();
  const riderId = user?.id ?? '';

  const offersQuery = useQuery({
    queryKey: ['rider-offers', riderId],
    queryFn: ({ signal }) => riderService.getPendingOffers(riderId, signal),
    enabled: riderId.length > 0,
    refetchInterval: 10_000,
  });

  const ordersQuery = useQuery({
    queryKey: ['orders', 'rider', 25],
    queryFn: ({ signal }) => orderService.listOrders(25, signal),
  });

  const pendingOffers = offersQuery.data ?? [];
  const orders = ordersQuery.data ?? [];
  const activeDeliveries = orders.filter(
    (o) => o.status === 'READY' || o.status === 'PICKED_UP',
  );
  const completedDeliveries = orders.filter((o) => o.status === 'DELIVERED');

  return (
    <div className="space-y-8">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-fg">Rider overview</h1>
          <p className="text-sm text-fg-muted">
            Manage shift availability, publish GPS pings, respond to offers, and complete deliveries.
          </p>
        </div>
        <Button
          variant="outline"
          size="sm"
          isLoading={offersQuery.isFetching || ordersQuery.isFetching}
          onClick={() => {
            void offersQuery.refetch();
            void ordersQuery.refetch();
          }}
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          Refresh
        </Button>
      </div>

      {offersQuery.error && (
        <ErrorBanner error={offersQuery.error} onRetry={() => void offersQuery.refetch()} />
      )}
      {ordersQuery.error && (
        <ErrorBanner error={ordersQuery.error} onRetry={() => void ordersQuery.refetch()} />
      )}

      <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
        {[
          { label: 'Pending offers', value: pendingOffers.length, loading: offersQuery.isLoading },
          { label: 'Active deliveries', value: activeDeliveries.length, loading: ordersQuery.isLoading },
          { label: 'Completed', value: completedDeliveries.length, loading: ordersQuery.isLoading },
        ].map((metric) => (
          <Card key={metric.label}>
            <CardContent className="p-5">
              <p className="text-xs text-fg-muted">{metric.label}</p>
              {metric.loading ? (
                <Skeleton className="mt-2 h-8 w-12" />
              ) : (
                <p className="mt-2 text-3xl font-semibold tracking-tight text-fg">{metric.value}</p>
              )}
            </CardContent>
          </Card>
        ))}
      </div>

      <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <MapPin className="h-4 w-4" aria-hidden="true" />
              Location &amp; Shift
            </CardTitle>
            <CardDescription>
              Go online or pause shift, and publish GPS updates every 5 seconds.
            </CardDescription>
          </CardHeader>
          <CardContent>
            <Link to="/rider/location">
              <Button variant="primary" size="sm" className="w-full sm:w-auto">
                Open shift controls
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Button>
            </Link>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <Bell className="h-4 w-4" aria-hidden="true" />
              Pending offers
            </CardTitle>
            <CardDescription>
              Review incoming dispatch offers before their 30-second expiry.
            </CardDescription>
          </CardHeader>
          <CardContent>
            <Link to="/rider/offers">
              <Button variant="outline" size="sm" className="w-full sm:w-auto">
                View offers ({pendingOffers.length})
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Button>
            </Link>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <Navigation className="h-4 w-4" aria-hidden="true" />
              Active deliveries
            </CardTitle>
            <CardDescription>
              Mark assigned orders picked up and delivered with state-machine checks.
            </CardDescription>
          </CardHeader>
          <CardContent>
            <Link to="/rider/deliveries">
              <Button variant="outline" size="sm" className="w-full sm:w-auto">
                Open deliveries ({activeDeliveries.length})
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Button>
            </Link>
          </CardContent>
        </Card>
      </div>
    </div>
  );
}
