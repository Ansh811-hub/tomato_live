package com.tomato.tomato_live.tracking;

import com.tomato.tomato_live.dto.EtaEstimate;
import com.tomato.tomato_live.dto.RiderLocationResponse;
import com.tomato.tomato_live.entity.Order;
import com.tomato.tomato_live.entity.OrderStatus;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.Optional;

@Component
public class StraightLineEtaEstimator implements EtaEstimator {

    private static final double EARTH_RADIUS_KM = 6371.0;
    private static final String METHOD_STRAIGHT_LINE = "STRAIGHT_LINE_ESTIMATE";

    private final TrackingProperties properties;

    public StraightLineEtaEstimator(TrackingProperties properties) {
        this.properties = properties;
    }

    @Override
    public EtaEstimate estimate(Order order, Optional<RiderLocationResponse> riderLocation, Instant now) {
        OrderStatus status = order.getStatus();

        if (status == OrderStatus.DELIVERED || status == OrderStatus.CANCELLED) {
            return EtaEstimate.unavailable("Order is in terminal state: " + status);
        }

        Double destLat = order.getDeliveryLatitude();
        Double destLng = order.getDeliveryLongitude();
        if (destLat == null || destLng == null) {
            return EtaEstimate.unavailable("Delivery destination coordinates are unavailable");
        }

        double speedKmPerMin = properties.getAverageSpeedKmh() / 60.0;

        if (status == OrderStatus.PICKED_UP) {
            if (riderLocation.isEmpty() || !riderLocation.get().isOnline()) {
                return EtaEstimate.unavailable("Rider location is unavailable or stale");
            }
            RiderLocationResponse loc = riderLocation.get();
            double distanceKm = haversineKm(loc.getLatitude(), loc.getLongitude(), destLat, destLng);
            int minutes = Math.max(1, (int) Math.ceil(distanceKm / speedKmPerMin));
            return new EtaEstimate(
                    minutes,
                    now.plusSeconds(minutes * 60L),
                    roundTwo(distanceKm),
                    METHOD_STRAIGHT_LINE,
                    false,
                    "Estimated from straight-line distance (no live road routing)"
            );
        }

        // Before pickup: include preparation/pickup delay when pickup coordinates exist.
        Double pickupLat = order.getPickupLatitude();
        Double pickupLng = order.getPickupLongitude();
        if (pickupLat == null || pickupLng == null) {
            return EtaEstimate.unavailable("Pickup coordinates are unavailable");
        }

        double pickupToDestKm = haversineKm(pickupLat, pickupLng, destLat, destLng);
        double riderToPickupKm = 0.0;
        boolean uncertain = false;
        String note = "Straight-line estimate including preparation/pickup buffer (no live road routing)";

        if (riderLocation.isPresent() && riderLocation.get().isOnline()) {
            RiderLocationResponse loc = riderLocation.get();
            riderToPickupKm = haversineKm(loc.getLatitude(), loc.getLongitude(), pickupLat, pickupLng);
        } else {
            uncertain = true;
            note = "Rider location unavailable or stale; straight-line estimate from restaurant only";
        }

        int delayMinutes = switch (status) {
            case PLACED -> properties.getPrepDelayMinutes() + properties.getPickupDelayMinutes();
            case ACCEPTED -> Math.max(1, properties.getPrepDelayMinutes() / 2) + properties.getPickupDelayMinutes();
            case READY -> properties.getPickupDelayMinutes();
            default -> 0;
        };

        double totalDistanceKm = riderToPickupKm + pickupToDestKm;
        int travelMinutes = (int) Math.ceil(totalDistanceKm / speedKmPerMin);
        int totalMinutes = Math.max(1, delayMinutes + travelMinutes);

        return new EtaEstimate(
                totalMinutes,
                now.plusSeconds(totalMinutes * 60L),
                roundTwo(totalDistanceKm),
                METHOD_STRAIGHT_LINE,
                uncertain,
                note
        );
    }

    public static double haversineKm(double lat1, double lng1, double lat2, double lng2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        double c = 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a));
        return EARTH_RADIUS_KM * c;
    }

    private double roundTwo(double value) {
        return Math.round(value * 100.0) / 100.0;
    }
}
