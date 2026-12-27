import { useCallback, useEffect, useMemo, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { setGlobalUnauthorizedHandler } from '../api/client';
import type { LoginRequest, RegisterRequest, Role, UserProfileResponse } from '../api/types';
import { authService } from '../services/authService';
import { AuthContext, type AuthContextValue } from './authContext';
import { defaultTokenStorage, type TokenStorage } from './tokenStorage';

interface AuthProviderProps {
  children: ReactNode;
  tokenStorage?: TokenStorage;
}

export function AuthProvider({ children, tokenStorage = defaultTokenStorage }: AuthProviderProps) {
  const queryClient = useQueryClient();
  const [user, setUser] = useState<UserProfileResponse | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(() => tokenStorage.getToken() !== null);

  const logout = useCallback(() => {
    tokenStorage.clear();
    setUser(null);
    queryClient.clear();
  }, [queryClient, tokenStorage]);

  useEffect(() => {
    setGlobalUnauthorizedHandler(logout);
    return () => setGlobalUnauthorizedHandler(null);
  }, [logout]);

  useEffect(() => {
    const token = tokenStorage.getToken();
    if (!token) {
      setIsLoading(false);
      return;
    }

    const controller = new AbortController();
    authService
      .getCurrentUser(controller.signal)
      .then((profile) => {
        if (!controller.signal.aborted) {
          setUser(profile);
        }
      })
      .catch(() => {
        if (!controller.signal.aborted) {
          tokenStorage.clear();
          setUser(null);
        }
      })
      .finally(() => {
        if (!controller.signal.aborted) {
          setIsLoading(false);
        }
      });

    return () => controller.abort();
  }, [tokenStorage]);

  const login = useCallback(
    async (request: LoginRequest): Promise<UserProfileResponse> => {
      const auth = await authService.login(request);
      tokenStorage.setSession(auth.accessToken, auth.expiresIn);
      try {
        const profile = await authService.getCurrentUser();
        setUser(profile);
        return profile;
      } catch (err) {
        tokenStorage.clear();
        setUser(null);
        throw err;
      }
    },
    [tokenStorage],
  );

  const register = useCallback(
    async (request: RegisterRequest): Promise<UserProfileResponse> => {
      const auth = await authService.register(request);
      tokenStorage.setSession(auth.accessToken, auth.expiresIn);
      try {
        const profile = await authService.getCurrentUser();
        setUser(profile);
        return profile;
      } catch (err) {
        tokenStorage.clear();
        setUser(null);
        throw err;
      }
    },
    [tokenStorage],
  );

  const hasRole = useCallback(
    (roles: Role[]) => (user ? roles.includes(user.role) : false),
    [user],
  );

  const value = useMemo<AuthContextValue>(
    () => ({
      user,
      isAuthenticated: user !== null,
      isLoading,
      login,
      register,
      logout,
      hasRole,
    }),
    [hasRole, isLoading, login, logout, register, user],
  );

  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}
