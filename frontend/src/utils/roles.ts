import type { Role } from '../api/types';

export function homePathForRole(role: Role): string {
  switch (role) {
    case 'CUSTOMER':
      return '/customer';
    case 'RESTAURANT':
      return '/restaurant';
    case 'RIDER':
      return '/rider';
    case 'ADMIN':
      return '/admin';
  }
}

export function roleLabel(role: Role): string {
  switch (role) {
    case 'CUSTOMER':
      return 'Customer';
    case 'RESTAURANT':
      return 'Restaurant';
    case 'RIDER':
      return 'Rider';
    case 'ADMIN':
      return 'Admin';
  }
}
