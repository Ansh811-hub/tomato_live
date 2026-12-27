package com.tomato.tomato_live.location;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class RiderLocationConfig {

    @Bean
    public Clock systemClock() {
        return Clock.systemUTC();
    }
}
