import { Outlet } from 'react-router-dom';
import { ClipboardList, CreditCard, Home } from 'lucide-react';
import { WorkspaceShell, type NavItem } from './WorkspaceShell';

const navItems: NavItem[] = [
  { label: 'Overview', to: '/restaurant', icon: <Home className="h-4 w-4" />, end: true },
  { label: 'Orders', to: '/restaurant/orders', icon: <ClipboardList className="h-4 w-4" /> },
  { label: 'Payments', to: '/restaurant/payments', icon: <CreditCard className="h-4 w-4" /> },
];

export function RestaurantLayout() {
  return (
    <WorkspaceShell workspaceTitle="Restaurant" navItems={navItems}>
      <Outlet />
    </WorkspaceShell>
  );
}
