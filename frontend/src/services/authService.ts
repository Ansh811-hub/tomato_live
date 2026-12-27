import { apiClient } from '../api/client';
import type {
  AuthResponse,
  LoginRequest,
  RegisterRequest,
  UserProfileResponse,
} from '../api/types';

export const authService = {
  register(request: RegisterRequest, signal?: AbortSignal): Promise<AuthResponse> {
    return apiClient<AuthResponse>('/api/auth/register', {
      method: 'POST',
      body: request,
      auth: false,
      signal,
    });
  },

  login(request: LoginRequest, signal?: AbortSignal): Promise<AuthResponse> {
    return apiClient<AuthResponse>('/api/auth/login', {
      method: 'POST',
      body: request,
      auth: false,
      signal,
    });
  },

  getCurrentUser(signal?: AbortSignal): Promise<UserProfileResponse> {
    return apiClient<UserProfileResponse>('/api/auth/me', {
      method: 'GET',
      auth: true,
      signal,
    });
  },
};
