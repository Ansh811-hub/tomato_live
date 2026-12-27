import { Link } from 'react-router-dom';
import type { ReactNode } from 'react';
import type { Role } from '../api/types';
import { useAuth } from './authContext';
import { homePathForRole, roleLabel } from '../utils/roles';
import { EmptyState } from '../components/EmptyState';
import { Button } from '../components/Button';
import { ShieldAlert } from 'lucide-react';

interface RoleGuardProps {
  allowedRoles: Role[];
  children: ReactNode;
}

export function RoleGuard({ allowedRoles, children }: RoleGuardProps) {
  const { user } = useAuth();

  if (!user || !allowedRoles.includes(user.role)) {
    const returnPath = user ? homePathForRole(user.role) : '/login';
    return (
      <div className="flex min-h-[60vh] items-center justify-center p-6">
        <EmptyState
          icon={<ShieldAlert className="h-5 w-5" aria-hidden="true" />}
          title="Access restricted"
          description={
            user
              ? `Your ${roleLabel(user.role)} account does not have permission to view this section.`
              : 'Please sign in with an authorized account to continue.'
          }
          action={
            <Link to={returnPath}>
              <Button variant="primary">Go to your workspace</Button>
            </Link>
          }
        />
      </div>
    );
  }

  return <>{children}</>;
}
