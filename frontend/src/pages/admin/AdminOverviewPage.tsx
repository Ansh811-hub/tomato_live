import { useQuery } from '@tanstack/react-query';
import { Link } from 'react-router-dom';
import { ArrowRight, ClipboardList, CreditCard, MapPin, RefreshCw } from 'lucide-react';
import { adminService } from '../../services/adminService';
import { orderService } from '../../services/orderService';
import { formatCurrency, formatDateTime } from '../../utils/format';
import { Badge } from '../../components/Badge';
import { Button } from '../../components/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/Card';
import { CopyIdButton } from '../../components/CopyIdButton';
import { EmptyState } from '../../components/EmptyState';
import { ErrorBanner } from '../../components/ErrorBanner';
import { OrderStatusBadge } from '../../components/OrderStatusBadge';
import { Skeleton } from '../../components/Skeleton';
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '../../components/Table';

export function AdminOverviewPage() {
  const metricsQuery = useQuery({
    queryKey: ['admin-metrics'],
    queryFn: ({ signal }) => adminService.getMetrics(signal),
  });

  const jobsQuery = useQuery({
    queryKey: ['admin-dispatch-jobs', 20],
    queryFn: ({ signal }) => adminService.getDispatchJobs(20, signal),
  });

  const ordersQuery = useQuery({
    queryKey: ['orders', 'admin', 20],
    queryFn: ({ signal }) => orderService.listOrders(20, signal),
  });

  const ridersQuery = useQuery({
    queryKey: ['admin-riders', 20],
    queryFn: ({ signal }) => adminService.getRiders(20, signal),
  });

  const metrics = metricsQuery.data;
  const orders = ordersQuery.data ?? [];
  const jobs = jobsQuery.data ?? [];
  const riders = ridersQuery.data ?? [];

  const totalOrders = metrics
    ? Object.values(metrics.ordersByStatus).reduce((sum, v) => sum + v, 0)
    : 0;
  const totalReady = metrics?.ordersByStatus.READY ?? 0;
  const totalDelivered = metrics?.ordersByStatus.DELIVERED ?? 0;
  const waitingJobs = metrics?.dispatchJobsByStatus.WAITING_OFFER ?? 0;

  const refreshAll = () => {
    void metricsQuery.refetch();
    void jobsQuery.refetch();
    void ordersQuery.refetch();
    void ridersQuery.refetch();
  };

  return (
    <div className="space-y-8">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-fg">Admin overview</h1>
          <p className="text-sm text-fg-muted">
            Real-time platform metrics derived from PostgreSQL via GET /api/admin/metrics and GET /api/admin/dispatch/jobs.
          </p>
        </div>
        <Button
          variant="outline"
          size="sm"
          isLoading={metricsQuery.isFetching || jobsQuery.isFetching}
          onClick={refreshAll}
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          Refresh
        </Button>
      </div>

      {metricsQuery.error && <ErrorBanner error={metricsQuery.error} onRetry={refreshAll} />}
      {jobsQuery.error && <ErrorBanner error={jobsQuery.error} onRetry={refreshAll} />}
      {ordersQuery.error && <ErrorBanner error={ordersQuery.error} onRetry={refreshAll} />}

      <div className="grid grid-cols-2 gap-4 lg:grid-cols-5">
        {[
          { label: 'Total orders', value: totalOrders },
          { label: 'Ready', value: totalReady },
          { label: 'Delivered', value: totalDelivered },
          { label: 'Waiting offers', value: waitingJobs },
          {
            label: 'Riders (busy / total)',
            value: metrics ? `${metrics.activeAssignedRiders} / ${metrics.totalRiders}` : '0 / 0',
          },
        ].map((metric) => (
          <Card key={metric.label}>
            <CardContent className="p-5">
              <p className="text-xs text-fg-muted">{metric.label}</p>
              {metricsQuery.isLoading ? (
                <Skeleton className="mt-2 h-8 w-14" />
              ) : (
                <p className="mt-2 text-2xl font-semibold tracking-tight text-fg">{metric.value}</p>
              )}
            </CardContent>
          </Card>
        ))}
      </div>

      <div className="grid grid-cols-1 gap-4 md:grid-cols-3">
        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <ClipboardList className="h-4 w-4" aria-hidden="true" />
              Orders
            </CardTitle>
            <CardDescription>Inspect orders and apply legal administrative overrides.</CardDescription>
          </CardHeader>
          <CardContent>
            <Link to="/admin/orders">
              <Button variant="primary" size="sm">
                Open inspector
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Button>
            </Link>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <CreditCard className="h-4 w-4" aria-hidden="true" />
              Payments
            </CardTitle>
            <CardDescription>Verify payment status, provider references, and failures.</CardDescription>
          </CardHeader>
          <CardContent>
            <Link to="/admin/payments">
              <Button variant="outline" size="sm">
                Inspect payments
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Button>
            </Link>
          </CardContent>
        </Card>

        <Card>
          <CardHeader>
            <CardTitle className="flex items-center gap-2 text-base">
              <MapPin className="h-4 w-4" aria-hidden="true" />
              Live tracking
            </CardTitle>
            <CardDescription>Observe authenticated SSE streams and event logs.</CardDescription>
          </CardHeader>
          <CardContent>
            <Link to="/admin/tracking">
              <Button variant="outline" size="sm">
                Open tracker
                <ArrowRight className="h-3.5 w-3.5" aria-hidden="true" />
              </Button>
            </Link>
          </CardContent>
        </Card>
      </div>

      {/* Dispatch jobs inspector */}
      <Card>
        <CardHeader>
          <CardTitle className="text-base">Recent dispatch jobs</CardTitle>
          <CardDescription>Asynchronous worker queue state and rider assignments.</CardDescription>
        </CardHeader>
        <CardContent>
          {jobsQuery.isLoading && <Skeleton className="h-32 w-full" />}
          {!jobsQuery.isLoading && jobs.length === 0 && (
            <EmptyState
              icon={<ClipboardList className="h-5 w-5" aria-hidden="true" />}
              title="No dispatch jobs yet"
              description="Paid orders marked READY enqueue a dispatch job here."
            />
          )}
          {jobs.length > 0 && (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Order</TableHead>
                  <TableHead>Job status</TableHead>
                  <TableHead>Attempts</TableHead>
                  <TableHead>Radius</TableHead>
                  <TableHead>Assigned rider</TableHead>
                  <TableHead>Updated</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {jobs.map((job) => (
                  <TableRow key={job.id}>
                    <TableCell>
                      <CopyIdButton value={job.orderId} />
                    </TableCell>
                    <TableCell>
                      <Badge variant={job.status === 'ASSIGNED' ? 'solid' : 'outline'}>
                        {job.status}
                      </Badge>
                    </TableCell>
                    <TableCell className="text-xs text-fg-muted">
                      {job.attempts} / {job.maxAttempts}
                    </TableCell>
                    <TableCell className="text-xs text-fg-muted">
                      {job.currentRadiusKm.toFixed(1)} km
                    </TableCell>
                    <TableCell>
                      {job.assignedRiderId ? (
                        <CopyIdButton value={job.assignedRiderId} />
                      ) : (
                        <span className="text-xs text-fg-muted">—</span>
                      )}
                    </TableCell>
                    <TableCell className="text-xs text-fg-muted">
                      {formatDateTime(job.updatedAt)}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      {/* Rider operational status */}
      <Card>
        <CardHeader>
          <CardTitle className="text-base">Rider capacity &amp; availability</CardTitle>
          <CardDescription>Authoritative PostgreSQL rider profiles via GET /api/admin/riders.</CardDescription>
        </CardHeader>
        <CardContent>
          {ridersQuery.isLoading && <Skeleton className="h-28 w-full" />}
          {ridersQuery.error && <ErrorBanner error={ridersQuery.error} onRetry={refreshAll} />}
          {!ridersQuery.isLoading && riders.length === 0 && (
            <EmptyState
              icon={<ClipboardList className="h-5 w-5" aria-hidden="true" />}
              title="No rider profiles yet"
              description="Riders appear here after registering or seeding profiles."
            />
          )}
          {riders.length > 0 && (
            <Table>
              <TableHeader>
                <TableRow>
                  <TableHead>Rider</TableHead>
                  <TableHead>Active / Capacity</TableHead>
                  <TableHead>Dispatch</TableHead>
                  <TableHead>Manual pause</TableHead>
                  <TableHead>Updated</TableHead>
                </TableRow>
              </TableHeader>
              <TableBody>
                {riders.map((r) => (
                  <TableRow key={r.riderId}>
                    <TableCell>
                      <CopyIdButton value={r.riderId} />
                    </TableCell>
                    <TableCell className="font-mono text-xs">
                      {r.activeAssignments} / {r.maxCapacity}
                    </TableCell>
                    <TableCell>
                      <Badge variant={r.dispatchEnabled ? 'solid' : 'outline'}>
                        {r.dispatchEnabled ? 'Enabled' : 'Disabled'}
                      </Badge>
                    </TableCell>
                    <TableCell>
                      <Badge variant={r.manuallyPaused ? 'outline' : 'subtle'}>
                        {r.manuallyPaused ? 'Paused' : 'Active'}
                      </Badge>
                    </TableCell>
                    <TableCell className="text-xs text-fg-muted">
                      {formatDateTime(r.updatedAt)}
                    </TableCell>
                  </TableRow>
                ))}
              </TableBody>
            </Table>
          )}
        </CardContent>
      </Card>

      {/* Latest orders */}
      <Card>
        <CardHeader>
          <CardTitle className="text-base">Latest platform orders</CardTitle>
          <CardDescription>Most recently created orders across all customers.</CardDescription>
        </CardHeader>
        <CardContent>
          {ordersQuery.isLoading && <Skeleton className="h-32 w-full" />}
          {!ordersQuery.isLoading && orders.length === 0 && (
            <EmptyState
              icon={<ClipboardList className="h-5 w-5" aria-hidden="true" />}
              title="No orders found"
              description="No orders exist in the database yet."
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
                {orders.slice(0, 10).map((order) => (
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
                      <Link to={`/admin/orders?orderId=${order.id}`}>
                        <Button variant="ghost" size="sm">
                          Inspect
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
