import { PaymentLookupCard } from '../../components/PaymentLookupCard';

export function AdminPaymentsPage() {
  return (
    <div className="space-y-6">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-fg">Payment inspector</h1>
        <p className="text-sm text-fg-muted">
          Inspect payment intents, mock gateway references, and webhook-driven outcomes.
        </p>
      </div>
      <PaymentLookupCard
        title="Inspect payment record"
        description="Look up any payment UUID using GET /api/payments/{id}."
      />
    </div>
  );
}
