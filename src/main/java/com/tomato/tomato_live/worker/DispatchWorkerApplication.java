package com.tomato.tomato_live.worker;

import com.tomato.tomato_live.TomatoLiveApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/**
 * Standalone entrypoint for running the asynchronous dispatch worker independently
 * from the HTTP API (compatible with Vercel Daemons / separate worker containers).
 *
 * Example local startup:
 *   mvnw.cmd spring-boot:run -Dspring-boot.run.main-class=com.tomato.tomato_live.worker.DispatchWorkerApplication
 */
public class DispatchWorkerApplication {

    public static void main(String[] args) {
        new SpringApplicationBuilder(TomatoLiveApplication.class)
                .web(WebApplicationType.NONE)
                .properties("dispatch.worker.enabled=true")
                .run(args);
    }
}
