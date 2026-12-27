import { PaymentLookupCard } from '../../components/PaymentLookupCard';

export function RestaurantPaymentsPage() {
  return (
    <div className="space-y-6">
      <div className="space-y-1">
        <h1 className="text-2xl font-semibold tracking-tight text-fg">Payments</h1>
        <p className="text-sm text-fg-muted">
          Inspect verified payment records associated with your restaurant orders.
        </p>
      </div>
      <PaymentLookupCard
        title="Inspect order payment"
        description="Look up a payment UUID via GET /api/payments/{id}. Only SUCCEEDED payments authorize rider dispatch."
      />
    </div>
  );
}
