import { apiClient } from '../api/client';

export interface RestaurantDto {
  id: string;
  ownerUserId: string | null;
  name: string;
  cuisine: string;
  description: string | null;
  address: string;
  latitude: number;
  longitude: number;
  open: boolean;
  createdAt: string;
}

export interface MenuItemDto {
  id: string;
  restaurantId: string;
  name: string;
  description: string | null;
  category: string;
  price: number;
  available: boolean;
  createdAt: string;
}

export const catalogService = {
  listRestaurants(signal?: AbortSignal): Promise<RestaurantDto[]> {
    return apiClient<RestaurantDto[]>('/api/restaurants', {
      method: 'GET',
      auth: false,
      signal,
    });
  },

  getRestaurant(id: string, signal?: AbortSignal): Promise<RestaurantDto> {
    return apiClient<RestaurantDto>(`/api/restaurants/${encodeURIComponent(id)}`, {
      method: 'GET',
      auth: false,
      signal,
    });
  },

  getMenu(restaurantId: string, signal?: AbortSignal): Promise<MenuItemDto[]> {
    return apiClient<MenuItemDto[]>(
      `/api/restaurants/${encodeURIComponent(restaurantId)}/menu`,
      {
        method: 'GET',
        auth: false,
        signal,
      },
    );
  },
};
