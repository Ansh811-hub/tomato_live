package com.tomato.tomato_live.tracking;

import com.tomato.tomato_live.dto.EtaEstimate;
import com.tomato.tomato_live.dto.RiderLocationResponse;
import com.tomato.tomato_live.entity.Order;

import java.time.Instant;
import java.util.Optional;

public interface EtaEstimator {

    EtaEstimate estimate(Order order, Optional<RiderLocationResponse> riderLocation, Instant now);
}
