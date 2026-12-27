import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { ArrowRight, ClipboardList, CreditCard, RefreshCw } from 'lucide-react';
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

export function RestaurantOverviewPage() {
  const ordersQuery = useQuery({
    queryKey: ['orders', 'restaurant', 25],
    queryFn: ({ signal }) => orderService.listOrders(25, signal),
  });

  const orders = ordersQuery.data ?? [];
  const placedCount = orders.filter((o) => o.status === 'PLACED').length;
  const acceptedCount = orders.filter((o) => o.status === 'ACCEPTED').length;
  const readyCount = orders.filter((o) => o.status === 'READY').length;
  const completedCount = orders.filter((o) => o.status === 'DELIVERED').length;

  return (
    <div className="space-y-8">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-fg">Restaurant overview</h1>
          <p className="text-sm text-fg-muted">
            Monitor incoming orders, prepare accepted tickets, and check verified payment states.
          </p>
        </div>
        <Button
          variant="outline"
          size="sm"
          isLoading={ordersQuery.isFetching}
          onClick={() => void ordersQuery.refetch()}
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          Refresh
        </Button>
      </div>

      {ordersQuery.error && (
        <ErrorBanner error={ordersQuery.error} onRetry={() => void ordersQuery.refetch()} />
      )}

      <div className="grid grid-cols-2 gap-4 lg:grid-cols-4">
        {[
          { label: 'Incoming (Placed)', value: placedCount },
          { label: 'Preparing (Accepted)', value: acceptedCount },
          { label: 'Ready for pickup', value: readyCount },
          { label: 'Delivered', value: completedCount },
        ].map((metric) => (
          <Card key={metric.label}>
            <CardContent className="p-5">
              <p className="text-xs text-fg-muted">{metric.label}</p>
              {ordersQuery.isLoading ? (
                <Skeleton className="mt-2 h-8 w-12" />
              ) : (
                <p className="mt-2 text-3xl font-semibold tracking-tight text-fg">{metric.value}</p>
              )}
            </CardContent>
          </Card>
        ))}
      </div>

      <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <ClipboardList className="h-4 w-4" aria-hidden="true" />
              Order management
            </CardTitle>
            <CardDescription>
              Accept incoming orders, mark tickets ready for rider dispatch, or cancel before pickup.
            </CardDescription>
          </CardHeader>
          <CardContent>
            <Link to="/restaurant/orders">
              <Button variant="primary" size="sm">
                Manage orders
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Button>
            </Link>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <CreditCard className="h-4 w-4" aria-hidden="true" />
              Payment lookup
            </CardTitle>
            <CardDescription>
              Inspect verified payment records by UUID. Unpaid orders do not dispatch when marked READY.
            </CardDescription>
          </CardHeader>
          <CardContent>
            <Link to="/restaurant/payments">
              <Button variant="outline" size="sm">
                Inspect payments
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Button>
            </Link>
          </CardContent>
        </Card>
      </div>

      <Card>
        <CardHeader>
          <CardTitle className="text-base">Recent orders</CardTitle>
          <CardDescription>Latest orders scoped to your restaurant account.</CardDescription>
        </CardHeader>
        <CardContent>
          {ordersQuery.isLoading && <Skeleton className="h-36 w-full" />}
          {!ordersQuery.isLoading && orders.length === 0 && (
            <EmptyState
              icon={<ClipboardList className="h-5 w-5" aria-hidden="true" />}
              title="No restaurant orders yet"
              description="Orders assigned to your restaurant UUID will appear here."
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
                {orders.slice(0, 8).map((order) => (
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
                      <Link to={`/restaurant/orders?orderId=${order.id}`}>
                        <Button variant="ghost" size="sm">
                          Open
                        </Button>
                      </Link>
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>
    </div>
  );
}
