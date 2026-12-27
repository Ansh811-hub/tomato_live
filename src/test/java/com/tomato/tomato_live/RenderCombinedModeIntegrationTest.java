package com.tomato.tomato_live;

import com.tomato.tomato_live.worker.DispatchWorkerRunner;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies the combined Render Free mode runs BOTH the HTTP API and exactly one
 * DispatchWorkerRunner loop in the same process, with idempotent start and clean shutdown.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("render")
@TestPropertySource(properties = {
        "dispatch.worker.poll-interval-ms=60000",
        "spring.datasource.hikari.maximum-pool-size=3",
        "payment.webhook-secret=whsec_render_profile_unit_test_secret_9876543210"
})
class RenderCombinedModeIntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Autowired
    private MockMvc mockMvc;

    @Test
    void renderProfileRunsHttpApiAndExactlyOneDispatchWorkerLoop() throws Exception {
        String[] runners = context.getBeanNamesForType(DispatchWorkerRunner.class);
        assertEquals(1, runners.length, "Expected exactly one DispatchWorkerRunner bean in render profile");

        DispatchWorkerRunner runner = context.getBean(DispatchWorkerRunner.class);
        assertTrue(runner.isRunning(), "Expected dispatch worker loop to be running in render profile");

        // Second start invocation must be an idempotent no-op (never spawns a second thread).
        runner.run(new DefaultApplicationArguments());
        assertTrue(runner.isRunning());

        // HTTP API health probes must remain healthy while worker runs in-process.
        mockMvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        mockMvc.perform(get("/actuator/health/readiness"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("UP"));

        runner.stop();
        assertFalse(runner.isRunning(), "Expected dispatch worker loop to stop cleanly on shutdown");
    }
}
