package com.tomato.tomato_live.location;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

@ConfigurationProperties(prefix = "rider.location")
@Validated
public class RiderLocationProperties {

    @Positive(message = "rider.location.offline-threshold-seconds must be positive")
    private long offlineThresholdSeconds = 60;

    @Positive(message = "rider.location.state-ttl-seconds must be positive")
    private long stateTtlSeconds = 120;

    @Positive(message = "rider.location.cleanup-batch-size must be positive")
    private int cleanupBatchSize = 500;

    @Positive(message = "rider.location.max-search-candidates must be positive")
    private int maxSearchCandidates = 200;

    @NotNull(message = "rider.location.key-prefix must not be null")
    private String keyPrefix = "";

    @AssertTrue(message = "rider.location.state-ttl-seconds must be greater than or equal to offline-threshold-seconds")
    public boolean isStateTtlValid() {
        return stateTtlSeconds >= offlineThresholdSeconds;
    }

    public long getOfflineThresholdSeconds() {
        return offlineThresholdSeconds;
    }

    public void setOfflineThresholdSeconds(long offlineThresholdSeconds) {
        this.offlineThresholdSeconds = offlineThresholdSeconds;
    }

    public long getStateTtlSeconds() {
        return stateTtlSeconds;
    }

    public void setStateTtlSeconds(long stateTtlSeconds) {
        this.stateTtlSeconds = stateTtlSeconds;
    }

    public int getCleanupBatchSize() {
        return cleanupBatchSize;
    }

    public void setCleanupBatchSize(int cleanupBatchSize) {
        this.cleanupBatchSize = cleanupBatchSize;
    }

    public int getMaxSearchCandidates() {
        return maxSearchCandidates;
    }

    public void setMaxSearchCandidates(int maxSearchCandidates) {
        this.maxSearchCandidates = maxSearchCandidates;
    }

    public String getKeyPrefix() {
        return keyPrefix;
    }

    public void setKeyPrefix(String keyPrefix) {
        this.keyPrefix = keyPrefix == null ? "" : keyPrefix;
    }
}
