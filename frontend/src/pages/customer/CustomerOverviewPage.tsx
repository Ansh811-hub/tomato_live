import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { ArrowRight, MapPin, MessageSquare, Package } from 'lucide-react';
import { orderService } from '../../services/orderService';
import { formatCurrency, formatDateTime } from '../../utils/format';
import { Button } from '../../components/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/Card';
import { CopyIdButton } from '../../components/CopyIdButton';
import { EmptyState } from '../../components/EmptyState';
import { ErrorBanner } from '../../components/ErrorBanner';
import { OrderStatusBadge } from '../../components/OrderStatusBadge';
import { Skeleton } from '../../components/Skeleton';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '../../components/Table';

export function CustomerOverviewPage() {
  const ordersQuery = useQuery({
    queryKey: ['orders', 'customer', 10],
    queryFn: ({ signal }) => orderService.listOrders(10, signal),
  });

  const orders = ordersQuery.data ?? [];
  const activeOrders = orders.filter((o) => o.status !== 'DELIVERED' && o.status !== 'CANCELLED');
  const deliveredCount = orders.filter((o) => o.status === 'DELIVERED').length;

  return (
    <div className="space-y-8">
      <div className="flex flex-wrap items-end justify-between gap-4">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-fg">Overview</h1>
          <p className="text-sm text-fg-muted">
            Place orders, initiate payments, track live deliveries, and get order support.
          </p>
        </div>
        <Link to="/customer/orders">
          <Button variant="primary">
            <Package className="h-4 w-4" aria-hidden="true" />
            Manage orders
          </Button>
        </Link>
      </div>

      <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>Recent orders</CardDescription>
            <CardTitle className="text-2xl">{ordersQuery.isLoading ? '—' : orders.length}</CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-fg-muted">Latest 10 from your account</CardContent>
        </Card>
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>Active deliveries</CardDescription>
            <CardTitle className="text-2xl">
              {ordersQuery.isLoading ? '—' : activeOrders.length}
            </CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-fg-muted">
            {activeOrders[0] ? (
              <Link
                to={`/customer/tracking?orderId=${activeOrders[0].id}`}
                className="inline-flex items-center gap-1 font-medium text-fg underline underline-offset-4"
              >
                Track latest <ArrowRight className="h-3 w-3" aria-hidden="true" />
              </Link>
            ) : (
              'No active orders'
            )}
          </CardContent>
        </Card>
        <Card>
          <CardHeader className="pb-2">
            <CardDescription>Delivered</CardDescription>
            <CardTitle className="text-2xl">
              {ordersQuery.isLoading ? '—' : deliveredCount}
            </CardTitle>
          </CardHeader>
          <CardContent className="text-xs text-fg-muted">Completed in recent list</CardContent>
        </Card>
      </div>

      <div className="grid grid-cols-1 gap-4 sm:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle className="text-base">Live tracking</CardTitle>
            <CardDescription>Follow rider location and straight-line ETA over SSE.</CardDescription>
          </CardHeader>
          <CardContent>
            <Link to="/customer/tracking">
              <Button variant="outline" size="sm">
                <MapPin className="h-3.5 w-3.5" aria-hidden="true" />
                Open tracking
              </Button>
            </Link>
          </CardContent>
        </Card>
        <Card>
          <CardHeader>
            <CardTitle className="text-base">AI order support</CardTitle>
            <CardDescription>Ask grounded questions backed by your real order data.</CardDescription>
          </CardHeader>
          <CardContent>
            <Link to="/customer/support">
              <Button variant="outline" size="sm">
                <MessageSquare className="h-3.5 w-3.5" aria-hidden="true" />
                Open support chat
              </Button>
            </Link>
          </CardContent>
        </Card>
      </div>

      <div className="space-y-3">
        <h2 className="text-base font-semibold tracking-tight text-fg">Recent orders</h2>
        {ordersQuery.isLoading && <Skeleton className="h-40 w-full" />}
        {ordersQuery.error && (
          <ErrorBanner error={ordersQuery.error} onRetry={() => void ordersQuery.refetch()} />
        )}
        {!ordersQuery.isLoading && !ordersQuery.error && orders.length === 0 && (
          <EmptyState
            icon={<Package className="h-5 w-5" aria-hidden="true" />}
            title="No orders yet"
            description="Create your first order to test payment initiation and real-time dispatch tracking."
            action={
              <Link to="/customer/orders">
                <Button variant="primary">Create order</Button>
              </Link>
            }
          />
        )}
        {orders.length > 0 && (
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
              {orders.map((order) => (
                <TableRow key={order.id}>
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
                    <Link to={`/customer/tracking?orderId=${order.id}`}>
                      <Button variant="ghost" size="sm">
                        Track
                      </Button>
                    </Link>
                  </TableCell>
                </TableRow>
              ))}
            </TableBody>
          </Table>
        )}
      </div>
    </div>
  );
}
