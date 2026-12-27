import { apiClient } from '../api/client';
import type {
  CreateOrderRequest,
  OrderResponse,
  OrderStatus,
  UpdateOrderStatusRequest,
} from '../api/types';

export const orderService = {
  listOrders(limit = 20, signal?: AbortSignal): Promise<OrderResponse[]> {
    return apiClient<OrderResponse[]>(`/api/orders?limit=${encodeURIComponent(String(limit))}`, {
      method: 'GET',
      signal,
    });
  },

  getOrderById(orderId: string, signal?: AbortSignal): Promise<OrderResponse> {
    return apiClient<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}`, {
      method: 'GET',
      signal,
    });
  },

  createOrder(
    request: CreateOrderRequest,
    idempotencyKey: string,
    signal?: AbortSignal,
  ): Promise<OrderResponse> {
    return apiClient<OrderResponse>('/api/orders', {
      method: 'POST',
      body: request,
      idempotencyKey,
      signal,
    });
  },

  updateOrderStatus(
    orderId: string,
    status: OrderStatus,
    signal?: AbortSignal,
  ): Promise<OrderResponse> {
    const body: UpdateOrderStatusRequest = { status };
    return apiClient<OrderResponse>(`/api/orders/${encodeURIComponent(orderId)}/status`, {
      method: 'POST',
      body,
      signal,
    });
  },
};
