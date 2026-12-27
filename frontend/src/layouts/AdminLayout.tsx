import { Outlet } from 'react-router-dom';
import { Activity, CreditCard, Home, Package } from 'lucide-react';
import { WorkspaceShell, type NavItem } from './WorkspaceShell';

const navItems: NavItem[] = [
  { label: 'Overview', to: '/admin', icon: <Home className="h-4 w-4" />, end: true },
  { label: 'Orders', to: '/admin/orders', icon: <Package className="h-4 w-4" /> },
  { label: 'Payments', to: '/admin/payments', icon: <CreditCard className="h-4 w-4" /> },
  { label: 'Tracking', to: '/admin/tracking', icon: <Activity className="h-4 w-4" /> },
];

export function AdminLayout() {
  return (
    <WorkspaceShell workspaceTitle="Admin" navItems={navItems}>
      <Outlet />
    </WorkspaceShell>
  );
}
