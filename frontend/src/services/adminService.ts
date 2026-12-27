import { apiClient } from '../api/client';

export interface AdminMetrics {
  generatedAt: string;
  ordersByStatus: Record<string, number>;
  ordersByPaymentStatus: Record<string, number>;
  dispatchJobsByStatus: Record<string, number>;
  offersByStatus: Record<string, number>;
  totalRiders: number;
  activeAssignedRiders: number;
}

export interface DispatchJobSummary {
  id: string;
  orderId: string;
  status: string;
  attempts: number;
  maxAttempts: number;
  currentRadiusKm: number;
  lastError: string | null;
  nextRunAt: string;
  updatedAt: string;
  assignedRiderId: string | null;
}

export interface RiderSummary {
  riderId: string;
  maxCapacity: number;
  activeAssignments: number;
  dispatchEnabled: boolean;
  manuallyPaused: boolean;
  updatedAt: string;
}

export const adminService = {
  getMetrics(signal?: AbortSignal): Promise<AdminMetrics> {
    return apiClient<AdminMetrics>('/api/admin/metrics', { method: 'GET', signal });
  },

  getDispatchJobs(limit = 30, signal?: AbortSignal): Promise<DispatchJobSummary[]> {
    return apiClient<DispatchJobSummary[]>(
      `/api/admin/dispatch/jobs?limit=${encodeURIComponent(String(limit))}`,
      { method: 'GET', signal },
    );
  },

  getRiders(limit = 50, signal?: AbortSignal): Promise<RiderSummary[]> {
    return apiClient<RiderSummary[]>(
      `/api/admin/riders?limit=${encodeURIComponent(String(limit))}`,
      { method: 'GET', signal },
    );
  },
};
