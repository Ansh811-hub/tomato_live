import { useEffect, useState } from 'react';
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query';
import { useNavigate } from 'react-router-dom';
import { Bell, Check, Clock, RefreshCw, X } from 'lucide-react';
import { useAuth } from '../../auth/authContext';
import type { RiderOfferResponse } from '../../api/types';
import { riderService } from '../../services/riderService';
import { formatDateTime } from '../../utils/format';
import { Badge } from '../../components/Badge';
import { Button } from '../../components/Button';
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '../../components/Card';
import { CopyIdButton } from '../../components/CopyIdButton';
import { EmptyState } from '../../components/EmptyState';
import { ErrorBanner } from '../../components/ErrorBanner';
import { Skeleton } from '../../components/Skeleton';
import { useToast } from '../../components/toastContext';

function secondsRemaining(expiresAt: string, nowMs: number): number {
  const diff = Math.floor((new Date(expiresAt).getTime() - nowMs) / 1000);
  return Math.max(0, diff);
}

export function RiderOffersPage() {
  const { user } = useAuth();
  const { notify } = useToast();
  const navigate = useNavigate();
  const queryClient = useQueryClient();
  const riderId = user?.id ?? '';

  const [nowMs, setNowMs] = useState(() => Date.now());
  const [actionError, setActionError] = useState<unknown>(null);

  useEffect(() => {
    const timer = window.setInterval(() => setNowMs(Date.now()), 1_000);
    return () => window.clearInterval(timer);
  }, []);

  const offersQuery = useQuery({
    queryKey: ['rider-offers', riderId],
    queryFn: ({ signal }) => riderService.getPendingOffers(riderId, signal),
    enabled: riderId.length > 0,
    refetchInterval: 5_000,
  });

  const acceptMutation = useMutation({
    mutationFn: (offerId: string) => riderService.acceptOffer(riderId, offerId),
    onSuccess: (offer: RiderOfferResponse) => {
      setActionError(null);
      notify({
        title: 'Offer accepted',
        description: `Order ${offer.orderId.slice(0, 8)} assigned to you.`,
      });
      void queryClient.invalidateQueries({ queryKey: ['rider-offers', riderId] });
      void queryClient.invalidateQueries({ queryKey: ['orders', 'rider'] });
      navigate(`/rider/deliveries?orderId=${offer.orderId}`);
    },
    onError: (err) => {
      setActionError(err);
      void queryClient.invalidateQueries({ queryKey: ['rider-offers', riderId] });
    },
  });

  const rejectMutation = useMutation({
    mutationFn: (offerId: string) => riderService.rejectOffer(riderId, offerId),
    onSuccess: () => {
      setActionError(null);
      notify({ title: 'Offer rejected', description: 'Returned to dispatch queue.' });
      void queryClient.invalidateQueries({ queryKey: ['rider-offers', riderId] });
    },
    onError: (err) => {
      setActionError(err);
      void queryClient.invalidateQueries({ queryKey: ['rider-offers', riderId] });
    },
  });

  const offers = offersQuery.data ?? [];

  return (
    <div className="space-y-6">
      <div className="flex flex-col gap-3 sm:flex-row sm:items-end sm:justify-between">
        <div className="space-y-1">
          <h1 className="text-2xl font-semibold tracking-tight text-fg">Pending offers</h1>
          <p className="text-sm text-fg-muted">
            Auto-refreshes every 5 seconds. Unaccepted offers expire automatically after 30 seconds.
          </p>
        </div>
        <Button
          variant="outline"
          size="sm"
          isLoading={offersQuery.isFetching}
          onClick={() => void offersQuery.refetch()}
        >
          <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
          Refresh
        </Button>
      </div>

      {offersQuery.error && (
        <ErrorBanner error={offersQuery.error} onRetry={() => void offersQuery.refetch()} />
      )}
      {actionError !== null && (
        <ErrorBanner error={actionError} onRetry={() => void offersQuery.refetch()} />
      )}

      {offersQuery.isLoading && (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          <Skeleton className="h-44 w-full" />
          <Skeleton className="h-44 w-full" />
        </div>
      )}

      {!offersQuery.isLoading && offers.length === 0 && (
        <EmptyState
          icon={<Bell className="h-5 w-5" aria-hidden="true" />}
          title="No pending offers"
          description="Keep your shift online with recent GPS pings to receive nearby dispatch offers."
        />
      )}

      {offers.length > 0 && (
        <div className="grid grid-cols-1 gap-4 md:grid-cols-2">
          {offers.map((offer) => {
            const remaining = secondsRemaining(offer.expiresAt, nowMs);
            const expired = remaining === 0;
            const busy =
              (acceptMutation.isPending && acceptMutation.variables === offer.id) ||
              (rejectMutation.isPending && rejectMutation.variables === offer.id);

            return (
              <Card key={offer.id}>
                <CardHeader className="flex flex-row items-start justify-between gap-2">
                  <div className="space-y-1">
                    <CardTitle className="text-base">Delivery offer</CardTitle>
                    <CardDescription className="flex items-center gap-1.5">
                      <span>Order</span>
                      <CopyIdButton value={offer.orderId} />
                    </CardDescription>
                  </div>
                  <Badge variant={expired ? 'outline' : 'solid'}>
                    <Clock className="mr-1 h-3 w-3" aria-hidden="true" />
                    {expired ? 'Expired' : `${remaining}s left`}
                  </Badge>
                </CardHeader>
                <CardContent className="space-y-4">
                  <dl className="grid grid-cols-2 gap-3 rounded-lg border border-border bg-surface-subtle/50 p-3 text-xs">
                    <div>
                      <dt className="text-fg-muted">Distance</dt>
                      <dd className="mt-0.5 text-sm font-semibold text-fg">
                        {offer.distanceKm.toFixed(2)} km
                      </dd>
                    </div>
                    <div>
                      <dt className="text-fg-muted">Expires at</dt>
                      <dd className="mt-0.5 text-fg">{formatDateTime(offer.expiresAt)}</dd>
                    </div>
                    <div className="col-span-2">
                      <dt className="text-fg-muted">Offer ID</dt>
                      <dd className="mt-0.5">
                        <CopyIdButton value={offer.id} compact={false} />
                      </dd>
                    </div>
                  </dl>

                  <div className="grid grid-cols-2 gap-3">
                    <Button
                      variant="primary"
                      size="sm"
                      disabled={expired || busy}
                      isLoading={acceptMutation.isPending && acceptMutation.variables === offer.id}
                      onClick={() => acceptMutation.mutate(offer.id)}
                    >
                      <Check className="h-4 w-4" aria-hidden="true" />
                      Accept
                    </Button>
                    <Button
                      variant="outline"
                      size="sm"
                      disabled={expired || busy}
                      isLoading={rejectMutation.isPending && rejectMutation.variables === offer.id}
                      onClick={() => rejectMutation.mutate(offer.id)}
                    >
                      <X className="h-4 w-4" aria-hidden="true" />
                      Reject
                    </Button>
                  </div>
                </CardContent>
              </Card>
            );
          })}
        </div>
      )}
    </div>
  );
}
