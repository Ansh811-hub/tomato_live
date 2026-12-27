import {
  Bike,
  CheckCircle2,
  ChefHat,
  Clock,
  PackageCheck,
  XCircle,
} from 'lucide-react';
import type { OrderStatus } from '../api/types';
import { statusLabel } from '../utils/orderTransitions';
import { Badge, type BadgeVariant } from './Badge';

interface OrderStatusBadgeProps {
  status: OrderStatus;
}

export function OrderStatusBadge({ status }: OrderStatusBadgeProps) {
  let variant: BadgeVariant = 'subtle';
  let icon = <Clock className="h-3 w-3" aria-hidden="true" />;

  switch (status) {
    case 'PLACED':
      variant = 'outline';
      icon = <Clock className="h-3 w-3" aria-hidden="true" />;
      break;
    case 'ACCEPTED':
      variant = 'subtle';
      icon = <ChefHat className="h-3 w-3" aria-hidden="true" />;
      break;
    case 'READY':
      variant = 'solid';
      icon = <PackageCheck className="h-3 w-3" aria-hidden="true" />;
      break;
    case 'PICKED_UP':
      variant = 'solid';
      icon = <Bike className="h-3 w-3" aria-hidden="true" />;
      break;
    case 'DELIVERED':
      variant = 'outline';
      icon = <CheckCircle2 className="h-3 w-3" aria-hidden="true" />;
      break;
    case 'CANCELLED':
      variant = 'outline';
      icon = <XCircle className="h-3 w-3" aria-hidden="true" />;
      break;
  }

  return (
    <Badge variant={variant} icon={icon}>
      {statusLabel(status)}
    </Badge>
  );
}
