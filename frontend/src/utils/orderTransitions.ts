import type { OrderStatus, Role } from '../api/types';

export const ORDER_LIFECYCLE_STEPS: OrderStatus[] = [
  'PLACED',
  'ACCEPTED',
  'READY',
  'PICKED_UP',
  'DELIVERED',
];

/**
 * Exact client-side mirror of backend OrderStatus.canTransitionTo().
 * Backend remains the authoritative security and state-machine boundary.
 */
export function getLegalNextStatuses(current: OrderStatus): OrderStatus[] {
  switch (current) {
    case 'PLACED':
      return ['ACCEPTED', 'CANCELLED'];
    case 'ACCEPTED':
      return ['READY', 'CANCELLED'];
    case 'READY':
      return ['PICKED_UP'];
    case 'PICKED_UP':
      return ['DELIVERED'];
    case 'DELIVERED':
    case 'CANCELLED':
      return [];
  }
}

export function getAllowedTransitionsForRole(current: OrderStatus, role: Role): OrderStatus[] {
  const legal = getLegalNextStatuses(current);
  switch (role) {
    case 'ADMIN':
      return legal;
    case 'CUSTOMER':
      return legal.filter((s) => s === 'CANCELLED');
    case 'RESTAURANT':
      return legal.filter((s) => s === 'ACCEPTED' || s === 'READY' || s === 'CANCELLED');
    case 'RIDER':
      return legal.filter((s) => s === 'PICKED_UP' || s === 'DELIVERED');
  }
}

export function statusLabel(status: OrderStatus): string {
  switch (status) {
    case 'PLACED':
      return 'Placed';
    case 'ACCEPTED':
      return 'Accepted';
    case 'READY':
      return 'Ready';
    case 'PICKED_UP':
      return 'Picked up';
    case 'DELIVERED':
      return 'Delivered';
    case 'CANCELLED':
      return 'Cancelled';
  }
}

export function transitionActionLabel(target: OrderStatus): string {
  switch (target) {
    case 'ACCEPTED':
      return 'Accept order';
    case 'READY':
      return 'Mark ready';
    case 'PICKED_UP':
      return 'Mark picked up';
    case 'DELIVERED':
      return 'Mark delivered';
    case 'CANCELLED':
      return 'Cancel order';
    case 'PLACED':
      return 'Mark placed';
  }
}
