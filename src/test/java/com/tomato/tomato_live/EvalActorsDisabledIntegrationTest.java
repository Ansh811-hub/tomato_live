package com.tomato.tomato_live;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class EvalActorsDisabledIntegrationTest {

    @Autowired
    private MockMvc mockMvc;

    @Test
    void evalActorsEndpointIsNotPubliclyAccessibleWhenFlagIsDisabled() throws Exception {
        mockMvc.perform(post("/api/eval/actors")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                { "riders": 1, "restaurants": 1, "customers": 1 }
                                """))
                .andExpect(status().isUnauthorized());
    }
}
