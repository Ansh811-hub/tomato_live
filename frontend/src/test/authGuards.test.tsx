import { describe, expect, it, vi } from 'vitest';
import { render, screen } from '@testing-library/react';
import { MemoryRouter, Route, Routes } from 'react-router-dom';
import { AuthContext, type AuthContextValue } from '../auth/authContext';
import { ProtectedRoute } from '../auth/ProtectedRoute';
import { RoleGuard } from '../auth/RoleGuard';
import type { Role } from '../api/types';

function makeAuthValue(role: Role | null): AuthContextValue {
  return {
    user: role
      ? {
          id: '00000000-0000-0000-0000-000000000001',
          email: 'user@example.com',
          fullName: 'Test User',
          role,
          enabled: true,
          createdAt: '2026-12-27T12:00:00Z',
        }
      : null,
    isAuthenticated: role !== null,
    isLoading: false,
    login: vi.fn(),
    register: vi.fn(),
    logout: vi.fn(),
    hasRole: (roles) => (role ? roles.includes(role) : false),
  };
}

describe('ProtectedRoute and RoleGuard', () => {
  it('redirects unauthenticated users to /login', () => {
    render(
      <AuthContext.Provider value={makeAuthValue(null)}>
        <MemoryRouter initialEntries={['/customer']}>
          <Routes>
            <Route path="/login" element={<div>Login View</div>} />
            <Route
              path="/customer"
              element={
                <ProtectedRoute>
                  <div>Secret Customer Area</div>
                </ProtectedRoute>
              }
            />
          </Routes>
        </MemoryRouter>
      </AuthContext.Provider>,
    );

    expect(screen.getByText('Login View')).toBeInTheDocument();
    expect(screen.queryByText('Secret Customer Area')).not.toBeInTheDocument();
  });

  it('blocks unauthorized roles and allows matching roles', () => {
    render(
      <AuthContext.Provider value={makeAuthValue('CUSTOMER')}>
        <MemoryRouter initialEntries={['/rider']}>
          <Routes>
            <Route
              path="/rider"
              element={
                <RoleGuard allowedRoles={['RIDER']}>
                  <div>Rider Workspace</div>
                </RoleGuard>
              }
            />
          </Routes>
        </MemoryRouter>
      </AuthContext.Provider>,
    );

    expect(screen.getByText('Access restricted')).toBeInTheDocument();
    expect(screen.queryByText('Rider Workspace')).not.toBeInTheDocument();
  });

  it('renders content when authenticated with an allowed role', () => {
    render(
      <AuthContext.Provider value={makeAuthValue('RIDER')}>
        <MemoryRouter initialEntries={['/rider']}>
          <Routes>
            <Route
              path="/rider"
              element={
                <ProtectedRoute>
                  <RoleGuard allowedRoles={['RIDER']}>
                    <div>Rider Workspace</div>
                  </RoleGuard>
                </ProtectedRoute>
              }
            />
          </Routes>
        </MemoryRouter>
      </AuthContext.Provider>,
    );

    expect(screen.getByText('Rider Workspace')).toBeInTheDocument();
  });
});
