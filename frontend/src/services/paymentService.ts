import { apiClient } from '../api/client';
import type { CreatePaymentRequest, PaymentResponse } from '../api/types';

export const paymentService = {
  createPayment(
    request: CreatePaymentRequest,
    idempotencyKey: string,
    signal?: AbortSignal,
  ): Promise<PaymentResponse> {
    return apiClient<PaymentResponse>('/api/payments', {
      method: 'POST',
      body: request,
      idempotencyKey,
      signal,
    });
  },

  getPaymentById(paymentId: string, signal?: AbortSignal): Promise<PaymentResponse> {
    return apiClient<PaymentResponse>(`/api/payments/${encodeURIComponent(paymentId)}`, {
      method: 'GET',
      signal,
    });
  },

  getLatestByOrder(orderId: string, signal?: AbortSignal): Promise<PaymentResponse> {
    return apiClient<PaymentResponse>(`/api/payments/by-order/${encodeURIComponent(orderId)}`, {
      method: 'GET',
      signal,
    });
  },

  mockComplete(
    paymentId: string,
    signal?: AbortSignal,
  ): Promise<{ status: string; orderPaymentStatus?: string }> {
    return apiClient<{ status: string; orderPaymentStatus?: string }>(
      `/api/payments/${encodeURIComponent(paymentId)}/mock-complete`,
      {
        method: 'POST',
        signal,
      },
    );
  },
};
