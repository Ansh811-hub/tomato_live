// Exact TypeScript mirrors of Tomato Live Spring Boot 4.2.1 DTOs and enums.
// Do NOT invent fields or endpoints not present in the backend source.

export type Role = 'CUSTOMER' | 'RESTAURANT' | 'RIDER' | 'ADMIN';

export type OrderStatus =
  | 'PLACED'
  | 'ACCEPTED'
  | 'READY'
  | 'PICKED_UP'
  | 'DELIVERED'
  | 'CANCELLED';

export type OrderPaymentStatus =
  | 'UNPAID'
  | 'PENDING'
  | 'PAID'
  | 'FAILED'
  | 'REFUND_PENDING'
  | 'REFUNDED';

export type PaymentStatus =
  | 'PENDING'
  | 'SUCCEEDED'
  | 'FAILED'
  | 'REFUND_PENDING'
  | 'REFUNDED';

export type OfferStatus =
  | 'PENDING'
  | 'ACCEPTED'
  | 'EXPIRED'
  | 'REJECTED'
  | 'CANCELLED';

// Auth DTOs
export interface RegisterRequest {
  email: string;
  password: string;
  fullName: string;
}

export interface LoginRequest {
  email: string;
  password: string;
}

export interface AuthResponse {
  accessToken: string;
  tokenType: string;
  expiresIn: number;
  userId: string;
  email: string;
  role: Role;
}

export interface UserProfileResponse {
  id: string;
  email: string;
  fullName: string;
  role: Role;
  enabled: boolean;
  createdAt: string;
}

// Order DTOs
export interface CreateOrderRequest {
  customerId: string;
  restaurantId: string;
  total: number;
  deliveryAddress: string;
  pickupLatitude?: number | null;
  pickupLongitude?: number | null;
  deliveryLatitude?: number | null;
  deliveryLongitude?: number | null;
}

export interface OrderResponse {
  id: string;
  customerId: string;
  restaurantId: string;
  riderId: string | null;
  total: number;
  status: OrderStatus;
  deliveryAddress: string;
  createdAt: string;
  updatedAt: string;
}

export interface UpdateOrderStatusRequest {
  status: OrderStatus;
}

// Payment DTOs
export interface CreatePaymentRequest {
  orderId: string;
  currency?: string;
}

export interface PaymentResponse {
  id: string;
  orderId: string;
  customerId: string;
  providerReference: string;
  provider: string;
  amount: number;
  currency: string;
  status: PaymentStatus;
  failureReason: string | null;
  createdAt: string;
  updatedAt: string;
}

// Rider DTOs
export interface UpdateRiderLocationRequest {
  latitude: number;
  longitude: number;
  available?: boolean;
}

export interface RiderLocationResponse {
  riderId: string;
  latitude: number;
  longitude: number;
  available: boolean;
  online: boolean;
  updatedAt: string;
}

export interface RiderOfferResponse {
  id: string;
  orderId: string;
  riderId: string;
  status: OfferStatus;
  distanceKm: number;
  createdAt: string;
  expiresAt: string;
  respondedAt: string | null;
}

// Tracking DTOs
export interface EtaEstimate {
  estimatedMinutes: number | null;
  estimatedArrivalAt: string | null;
  distanceKm: number | null;
  method: string;
  uncertain: boolean;
  note: string;
}

export interface OrderTrackingSnapshot {
  orderId: string;
  status: OrderStatus;
  paymentStatus: string;
  assignedRiderId: string | null;
  riderOnline: boolean | null;
  riderAvailable: boolean | null;
  latitude: number | null;
  longitude: number | null;
  lastLocationUpdateAt: string | null;
  eta: EtaEstimate | null;
  snapshotAt: string;
}

export type TrackingEventType =
  | 'SNAPSHOT'
  | 'HEARTBEAT'
  | 'LOCATION_UPDATE'
  | 'STATUS_CHANGE'
  | 'RIDER_ASSIGNED'
  | 'ORDER_TERMINAL';

export interface TrackingEvent {
  eventId: string;
  type: Exclude<TrackingEventType, 'SNAPSHOT' | 'HEARTBEAT'> | string;
  orderId: string;
  orderStatus: OrderStatus;
  riderId: string | null;
  riderOnline: boolean | null;
  latitude: number | null;
  longitude: number | null;
  eta: EtaEstimate | null;
  timestamp: string;
}

export interface HeartbeatEvent {
  timestamp: string;
}

// AI Support DTOs
export interface SupportChatRequest {
  message: string;
  conversationId?: string | null;
}

export interface SupportChatResponse {
  conversationId: string;
  reply: string;
  toolsUsed: string[];
  timestamp: string;
}

// Backend JSON error formats
export interface ValidationErrorPayload {
  timestamp?: string;
  status: number;
  error: string;
  messages: Record<string, string>;
}

export interface StandardErrorPayload {
  timestamp?: string;
  status: number;
  error: string;
  message?: string;
}
