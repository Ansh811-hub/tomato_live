import { apiClient } from '../api/client';
import type {
  RiderLocationResponse,
  RiderOfferResponse,
  UpdateRiderLocationRequest,
} from '../api/types';

export const riderService = {
  updateLocation(
    riderId: string,
    request: UpdateRiderLocationRequest,
    signal?: AbortSignal,
  ): Promise<RiderLocationResponse> {
    return apiClient<RiderLocationResponse>(
      `/api/riders/${encodeURIComponent(riderId)}/location`,
      {
        method: 'POST',
        body: request,
        signal,
      },
    );
  },

  getPendingOffers(riderId: string, signal?: AbortSignal): Promise<RiderOfferResponse[]> {
    return apiClient<RiderOfferResponse[]>(
      `/api/riders/${encodeURIComponent(riderId)}/offers`,
      {
        method: 'GET',
        signal,
      },
    );
  },

  acceptOffer(
    riderId: string,
    offerId: string,
    signal?: AbortSignal,
  ): Promise<RiderOfferResponse> {
    return apiClient<RiderOfferResponse>(
      `/api/riders/${encodeURIComponent(riderId)}/offers/${encodeURIComponent(offerId)}/accept`,
      {
        method: 'POST',
        signal,
      },
    );
  },

  rejectOffer(
    riderId: string,
    offerId: string,
    signal?: AbortSignal,
  ): Promise<RiderOfferResponse> {
    return apiClient<RiderOfferResponse>(
      `/api/riders/${encodeURIComponent(riderId)}/offers/${encodeURIComponent(offerId)}/reject`,
      {
        method: 'POST',
        signal,
      },
    );
  },
};
