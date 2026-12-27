import { Outlet } from 'react-router-dom';
import { Home, MapPin, MessageSquare, Package, Store } from 'lucide-react';
import { WorkspaceShell, type NavItem } from './WorkspaceShell';

const navItems: NavItem[] = [
  { label: 'Overview', to: '/customer', icon: <Home className="h-4 w-4" />, end: true },
  { label: 'Restaurants', to: '/customer/restaurants', icon: <Store className="h-4 w-4" /> },
  { label: 'Orders', to: '/customer/orders', icon: <Package className="h-4 w-4" /> },
  { label: 'Tracking', to: '/customer/tracking', icon: <MapPin className="h-4 w-4" /> },
  { label: 'Support', to: '/customer/support', icon: <MessageSquare className="h-4 w-4" /> },
];

export function CustomerLayout() {
  return (
    <WorkspaceShell workspaceTitle="Customer" navItems={navItems}>
      <Outlet />
    </WorkspaceShell>
  );
}
