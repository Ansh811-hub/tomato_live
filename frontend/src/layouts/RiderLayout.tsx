import { Outlet } from 'react-router-dom';
import { Bike, Home, Inbox, Navigation } from 'lucide-react';
import { WorkspaceShell, type NavItem } from './WorkspaceShell';

const navItems: NavItem[] = [
  { label: 'Overview', to: '/rider', icon: <Home className="h-4 w-4" />, end: true },
  { label: 'Offers', to: '/rider/offers', icon: <Inbox className="h-4 w-4" /> },
  { label: 'Location', to: '/rider/location', icon: <Navigation className="h-4 w-4" /> },
  { label: 'Deliveries', to: '/rider/deliveries', icon: <Bike className="h-4 w-4" /> },
];

export function RiderLayout() {
  return (
    <WorkspaceShell workspaceTitle="Rider" navItems={navItems}>
      <Outlet />
    </WorkspaceShell>
  );
}
