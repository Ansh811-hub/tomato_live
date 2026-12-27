package com.tomato.tomato_live.dispatch;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties(prefix = "dispatch")
@Validated
public class DispatchProperties {

    @Positive
    private int defaultRiderCapacity = 2;

    @Positive
    private long offerTtlSeconds = 30;

    @Positive
    private double initialRadiusKm = 2.0;

    @Positive
    private double radiusStepKm = 2.0;

    @Positive
    private double maxRadiusKm = 10.0;

    @Positive
    private int maxAttempts = 5;

    @Positive
    private long retryDelaySeconds = 10;

    @Positive
    private int jobBatchSize = 20;

    @Positive
    private int offerExpiryBatchSize = 50;

    @Positive
    private long claimLeaseSeconds = 15;

    @Positive
    private int candidateSearchLimit = 50;

    @DecimalMin("-90.0")
    @DecimalMax("90.0")
    private double defaultPickupLatitude = 28.6279;

    @DecimalMin("-180.0")
    @DecimalMax("180.0")
    private double defaultPickupLongitude = 77.3649;

    private WorkerProperties worker = new WorkerProperties();

    @AssertTrue(message = "dispatch.max-radius-km must be greater than or equal to dispatch.initial-radius-km")
    public boolean isRadiusRangeValid() {
        return maxRadiusKm >= initialRadiusKm;
    }

    public int getDefaultRiderCapacity() {
        return defaultRiderCapacity;
    }

    public void setDefaultRiderCapacity(int defaultRiderCapacity) {
        this.defaultRiderCapacity = defaultRiderCapacity;
    }

    public long getOfferTtlSeconds() {
        return offerTtlSeconds;
    }

    public void setOfferTtlSeconds(long offerTtlSeconds) {
        this.offerTtlSeconds = offerTtlSeconds;
    }

    public double getInitialRadiusKm() {
        return initialRadiusKm;
    }

    public void setInitialRadiusKm(double initialRadiusKm) {
        this.initialRadiusKm = initialRadiusKm;
    }

    public double getRadiusStepKm() {
        return radiusStepKm;
    }

    public void setRadiusStepKm(double radiusStepKm) {
        this.radiusStepKm = radiusStepKm;
    }

    public double getMaxRadiusKm() {
        return maxRadiusKm;
    }

    public void setMaxRadiusKm(double maxRadiusKm) {
        this.maxRadiusKm = maxRadiusKm;
    }

    public int getMaxAttempts() {
        return maxAttempts;
    }

    public void setMaxAttempts(int maxAttempts) {
        this.maxAttempts = maxAttempts;
    }

    public long getRetryDelaySeconds() {
        return retryDelaySeconds;
    }

    public void setRetryDelaySeconds(long retryDelaySeconds) {
        this.retryDelaySeconds = retryDelaySeconds;
    }

    public int getJobBatchSize() {
        return jobBatchSize;
    }

    public void setJobBatchSize(int jobBatchSize) {
        this.jobBatchSize = jobBatchSize;
    }

    public int getOfferExpiryBatchSize() {
        return offerExpiryBatchSize;
    }

    public void setOfferExpiryBatchSize(int offerExpiryBatchSize) {
        this.offerExpiryBatchSize = offerExpiryBatchSize;
    }

    public long getClaimLeaseSeconds() {
        return claimLeaseSeconds;
    }

    public void setClaimLeaseSeconds(long claimLeaseSeconds) {
        this.claimLeaseSeconds = claimLeaseSeconds;
    }

    public int getCandidateSearchLimit() {
        return candidateSearchLimit;
    }

    public void setCandidateSearchLimit(int candidateSearchLimit) {
        this.candidateSearchLimit = candidateSearchLimit;
    }

    public double getDefaultPickupLatitude() {
        return defaultPickupLatitude;
    }

    public void setDefaultPickupLatitude(double defaultPickupLatitude) {
        this.defaultPickupLatitude = defaultPickupLatitude;
    }

    public double getDefaultPickupLongitude() {
        return defaultPickupLongitude;
    }

    public void setDefaultPickupLongitude(double defaultPickupLongitude) {
        this.defaultPickupLongitude = defaultPickupLongitude;
    }

    public WorkerProperties getWorker() {
        return worker;
    }

    public void setWorker(WorkerProperties worker) {
        this.worker = worker == null ? new WorkerProperties() : worker;
    }

    public static class WorkerProperties {

        private boolean enabled = false;

        @Positive
        private long pollIntervalMs = 1000;

        public boolean isEnabled() {
            return enabled;
        }

        public void setEnabled(boolean enabled) {
            this.enabled = enabled;
        }

        public long getPollIntervalMs() {
            return pollIntervalMs;
        }

        public void setPollIntervalMs(long pollIntervalMs) {
            this.pollIntervalMs = pollIntervalMs;
        }
    }
}
