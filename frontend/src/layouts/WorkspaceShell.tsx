import type { ReactNode } from 'react';
import { NavLink } from 'react-router-dom';
import { LogOut, Menu, X } from 'lucide-react';
import { useState } from 'react';
import { useAuth } from '../auth/authContext';
import { roleLabel } from '../utils/roles';
import { cn } from '../utils/cn';
import { Badge } from '../components/Badge';
import { Button } from '../components/Button';
import { ThemeToggle } from '../components/ThemeToggle';

export interface NavItem {
  label: string;
  to: string;
  icon: ReactNode;
  end?: boolean;
}

interface WorkspaceShellProps {
  workspaceTitle: string;
  navItems: NavItem[];
  children: ReactNode;
}

export function WorkspaceShell({ workspaceTitle, navItems, children }: WorkspaceShellProps) {
  const { user, logout } = useAuth();
  const [mobileOpen, setMobileOpen] = useState(false);

  const renderLinks = (onNavigate?: () => void) => (
    <nav aria-label={`${workspaceTitle} navigation`} className="space-y-1">
      {navItems.map((item) => (
        <NavLink
          key={item.to}
          to={item.to}
          end={item.end}
          onClick={onNavigate}
          className={({ isActive }) =>
            cn(
              'flex items-center gap-2.5 rounded-md px-3 py-2 text-sm font-medium transition-colors duration-150',
              isActive
                ? 'bg-accent text-accent-fg'
                : 'text-fg-muted hover:bg-surface-subtle hover:text-fg',
            )
          }
        >
          <span className="shrink-0" aria-hidden="true">
            {item.icon}
          </span>
          <span className="truncate">{item.label}</span>
        </NavLink>
      ))}
    </nav>
  );

  return (
    <div className="min-h-screen bg-bg text-fg">
      {/* Top header */}
      <header className="sticky top-0 z-30 flex h-14 items-center justify-between border-b border-border bg-surface/95 px-4 backdrop-blur lg:px-6">
        <div className="flex items-center gap-3">
          <button
            type="button"
            onClick={() => setMobileOpen((open) => !open)}
            aria-label={mobileOpen ? 'Close navigation menu' : 'Open navigation menu'}
            aria-expanded={mobileOpen}
            className="inline-flex h-9 w-9 items-center justify-center rounded-md border border-border text-fg hover:bg-surface-subtle lg:hidden"
          >
            {mobileOpen ? (
              <X className="h-4 w-4" aria-hidden="true" />
            ) : (
              <Menu className="h-4 w-4" aria-hidden="true" />
            )}
          </button>
          <span className="text-sm font-semibold tracking-tight text-fg">Tomato Live</span>
          <span className="text-border" aria-hidden="true">
            /
          </span>
          <span className="text-sm text-fg-muted">{workspaceTitle}</span>
        </div>

        <div className="flex items-center gap-2.5">
          {user && (
            <Badge variant="outline" className="hidden sm:inline-flex">
              {roleLabel(user.role)}
            </Badge>
          )}
          <ThemeToggle />
          <Button variant="ghost" size="sm" onClick={logout} aria-label="Sign out">
            <LogOut className="h-3.5 w-3.5" aria-hidden="true" />
            <span className="hidden sm:inline">Sign out</span>
          </Button>
        </div>
      </header>

      <div className="mx-auto flex w-full max-w-7xl">
        {/* Desktop sidebar */}
        <aside className="hidden w-60 shrink-0 border-r border-border px-4 py-6 lg:block">
          {renderLinks()}
          {user && (
            <div className="mt-8 border-t border-border pt-4">
              <p className="truncate text-xs font-medium text-fg">{user.fullName}</p>
              <p className="truncate text-xs text-fg-muted">{user.email}</p>
            </div>
          )}
        </aside>

        {/* Mobile slide-down navigation */}
        {mobileOpen && (
          <div className="fixed inset-x-0 top-14 z-20 border-b border-border bg-surface p-4 shadow-[var(--shadow-elevated)] lg:hidden">
            {renderLinks(() => setMobileOpen(false))}
            {user && (
              <div className="mt-4 border-t border-border pt-3">
                <p className="truncate text-xs font-medium text-fg">{user.fullName}</p>
                <p className="truncate text-xs text-fg-muted">{user.email}</p>
              </div>
            )}
          </div>
        )}

        {/* Main workspace content */}
        <main className="min-w-0 flex-1 px-4 py-8 lg:px-8">{children}</main>
      </div>
    </div>
  );
}
