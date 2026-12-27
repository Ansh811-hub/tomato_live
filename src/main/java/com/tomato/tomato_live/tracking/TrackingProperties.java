package com.tomato.tomato_live.tracking;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties(prefix = "tracking")
@Validated
public class TrackingProperties {

    @Positive
    private double averageSpeedKmh = 25.0;

    @Positive
    private int prepDelayMinutes = 12;

    @Positive
    private int pickupDelayMinutes = 5;

    @Positive
    private long sseTimeoutMs = 300_000L;

    @Positive
    private long heartbeatIntervalSeconds = 15L;

    @Positive
    private int maxConnections = 1000;

    @NotNull
    private String channelPrefix = "tracking:order:";

    public double getAverageSpeedKmh() {
        return averageSpeedKmh;
    }

    public void setAverageSpeedKmh(double averageSpeedKmh) {
        this.averageSpeedKmh = averageSpeedKmh;
    }

    public int getPrepDelayMinutes() {
        return prepDelayMinutes;
    }

    public void setPrepDelayMinutes(int prepDelayMinutes) {
        this.prepDelayMinutes = prepDelayMinutes;
    }

    public int getPickupDelayMinutes() {
        return pickupDelayMinutes;
    }

    public void setPickupDelayMinutes(int pickupDelayMinutes) {
        this.pickupDelayMinutes = pickupDelayMinutes;
    }

    public long getSseTimeoutMs() {
        return sseTimeoutMs;
    }

    public void setSseTimeoutMs(long sseTimeoutMs) {
        this.sseTimeoutMs = sseTimeoutMs;
    }

    public long getHeartbeatIntervalSeconds() {
        return heartbeatIntervalSeconds;
    }

    public void setHeartbeatIntervalSeconds(long heartbeatIntervalSeconds) {
        this.heartbeatIntervalSeconds = heartbeatIntervalSeconds;
    }

    public int getMaxConnections() {
        return maxConnections;
    }

    public void setMaxConnections(int maxConnections) {
        this.maxConnections = maxConnections;
    }

    public String getChannelPrefix() {
        return channelPrefix;
    }

    public void setChannelPrefix(String channelPrefix) {
        this.channelPrefix = channelPrefix == null ? "tracking:order:" : channelPrefix;
    }
}
