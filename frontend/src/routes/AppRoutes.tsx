import { Link, Navigate, Route, Routes } from 'react-router-dom';
import { useAuth } from '../auth/authContext';
import { ProtectedRoute } from '../auth/ProtectedRoute';
import { RoleGuard } from '../auth/RoleGuard';
import { homePathForRole } from '../utils/roles';
import { CustomerLayout } from '../layouts/CustomerLayout';
import { RestaurantLayout } from '../layouts/RestaurantLayout';
import { RiderLayout } from '../layouts/RiderLayout';
import { AdminLayout } from '../layouts/AdminLayout';
import { LoginPage } from '../pages/LoginPage';
import { RegisterPage } from '../pages/RegisterPage';
import { CustomerOverviewPage } from '../pages/customer/CustomerOverviewPage';
import { CustomerRestaurantsPage } from '../pages/customer/CustomerRestaurantsPage';
import { CustomerOrdersPage } from '../pages/customer/CustomerOrdersPage';
import { CustomerTrackingPage } from '../pages/customer/CustomerTrackingPage';
import { CustomerSupportPage } from '../pages/customer/CustomerSupportPage';
import { RestaurantOverviewPage } from '../pages/restaurant/RestaurantOverviewPage';
import { RestaurantOrdersPage } from '../pages/restaurant/RestaurantOrdersPage';
import { RestaurantPaymentsPage } from '../pages/restaurant/RestaurantPaymentsPage';
import { RiderOverviewPage } from '../pages/rider/RiderOverviewPage';
import { RiderOffersPage } from '../pages/rider/RiderOffersPage';
import { RiderLocationPage } from '../pages/rider/RiderLocationPage';
import { RiderDeliveriesPage } from '../pages/rider/RiderDeliveriesPage';
import { AdminOverviewPage } from '../pages/admin/AdminOverviewPage';
import { AdminOrdersPage } from '../pages/admin/AdminOrdersPage';
import { AdminPaymentsPage } from '../pages/admin/AdminPaymentsPage';
import { AdminTrackingPage } from '../pages/admin/AdminTrackingPage';
import { EmptyState } from '../components/EmptyState';
import { Button } from '../components/Button';

function RootRedirect() {
  const { user, isAuthenticated, isLoading } = useAuth();
  if (isLoading) {
    return null;
  }
  if (!isAuthenticated || !user) {
    return <Navigate to="/login" replace />;
  }
  return <Navigate to={homePathForRole(user.role)} replace />;
}

export function AppRoutes() {
  return (
    <Routes>
      <Route path="/" element={<RootRedirect />} />
      <Route path="/login" element={<LoginPage />} />
      <Route path="/register" element={<RegisterPage />} />

      {/* Customer workspace */}
      <Route
        path="/customer"
        element={
          <ProtectedRoute>
            <RoleGuard allowedRoles={['CUSTOMER']}>
              <CustomerLayout />
            </RoleGuard>
          </ProtectedRoute>
        }
      >
        <Route index element={<CustomerOverviewPage />} />
        <Route path="restaurants" element={<CustomerRestaurantsPage />} />
        <Route path="orders" element={<CustomerOrdersPage />} />
        <Route path="tracking" element={<CustomerTrackingPage />} />
        <Route path="support" element={<CustomerSupportPage />} />
      </Route>

      {/* Restaurant workspace */}
      <Route
        path="/restaurant"
        element={
          <ProtectedRoute>
            <RoleGuard allowedRoles={['RESTAURANT']}>
              <RestaurantLayout />
            </RoleGuard>
          </ProtectedRoute>
        }
      >
        <Route index element={<RestaurantOverviewPage />} />
        <Route path="orders" element={<RestaurantOrdersPage />} />
        <Route path="payments" element={<RestaurantPaymentsPage />} />
      </Route>

      {/* Rider workspace */}
      <Route
        path="/rider"
        element={
          <ProtectedRoute>
            <RoleGuard allowedRoles={['RIDER']}>
              <RiderLayout />
            </RoleGuard>
          </ProtectedRoute>
        }
      >
        <Route index element={<RiderOverviewPage />} />
        <Route path="offers" element={<RiderOffersPage />} />
        <Route path="location" element={<RiderLocationPage />} />
        <Route path="deliveries" element={<RiderDeliveriesPage />} />
      </Route>

      {/* Admin workspace */}
      <Route
        path="/admin"
        element={
          <ProtectedRoute>
            <RoleGuard allowedRoles={['ADMIN']}>
              <AdminLayout />
            </RoleGuard>
          </ProtectedRoute>
        }
      >
        <Route index element={<AdminOverviewPage />} />
        <Route path="orders" element={<AdminOrdersPage />} />
        <Route path="payments" element={<AdminPaymentsPage />} />
        <Route path="tracking" element={<AdminTrackingPage />} />
      </Route>

      <Route
        path="*"
        element={
          <div className="flex min-h-screen items-center justify-center bg-bg p-6">
            <EmptyState
              title="Page not found"
              description="The route you requested does not exist."
              action={
                <Link to="/">
                  <Button variant="primary">Return home</Button>
                </Link>
              }
            />
          </div>
        }
      />
    </Routes>
  );
}
