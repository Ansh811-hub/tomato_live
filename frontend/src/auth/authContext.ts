import { createContext, useContext } from 'react';
import type { LoginRequest, RegisterRequest, Role, UserProfileResponse } from '../api/types';

export interface AuthContextValue {
  user: UserProfileResponse | null;
  isAuthenticated: boolean;
  isLoading: boolean;
  login: (request: LoginRequest) => Promise<UserProfileResponse>;
  register: (request: RegisterRequest) => Promise<UserProfileResponse>;
  logout: () => void;
  hasRole: (roles: Role[]) => boolean;
}

export const AuthContext = createContext<AuthContextValue | null>(null);

export function useAuth(): AuthContextValue {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return ctx;
}
