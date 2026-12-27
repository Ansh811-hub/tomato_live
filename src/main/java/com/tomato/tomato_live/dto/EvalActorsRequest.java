package com.tomato.tomato_live.dto;

import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

public class EvalActorsRequest {

    @Min(0)
    @Max(500)
    private int riders = 0;

    @Min(0)
    @Max(100)
    private int restaurants = 0;

    @Min(0)
    @Max(500)
    private int customers = 0;

    @JsonAlias({"rider_capacity", "capacity"})
    @Min(1)
    @Max(20)
    private int riderCapacity = 2;

    @Valid
    private NearLocation near;

    public int getRiders() {
        return riders;
    }

    public void setRiders(int riders) {
        this.riders = riders;
    }

    public int getRestaurants() {
        return restaurants;
    }

    public void setRestaurants(int restaurants) {
        this.restaurants = restaurants;
    }

    public int getCustomers() {
        return customers;
    }

    public void setCustomers(int customers) {
        this.customers = customers;
    }

    public int getRiderCapacity() {
        return riderCapacity;
    }

    public void setRiderCapacity(int riderCapacity) {
        this.riderCapacity = riderCapacity;
    }

    public NearLocation getNear() {
        return near;
    }

    public void setNear(NearLocation near) {
        this.near = near;
    }

    public static class NearLocation {

        @JsonAlias("lat")
        @DecimalMin("-90.0")
        @DecimalMax("90.0")
        private double latitude = 28.6279;

        @JsonAlias("lng")
        @DecimalMin("-180.0")
        @DecimalMax("180.0")
        private double longitude = 77.3649;

        public double getLatitude() {
            return latitude;
        }

        public void setLatitude(double latitude) {
            this.latitude = latitude;
        }

        public double getLongitude() {
            return longitude;
        }

        public void setLongitude(double longitude) {
            this.longitude = longitude;
        }
    }
}
