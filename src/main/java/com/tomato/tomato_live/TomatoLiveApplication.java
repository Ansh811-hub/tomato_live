
package com.tomato.tomato_live;

import com.tomato.tomato_live.dispatch.DispatchProperties;
import com.tomato.tomato_live.location.RiderLocationProperties;
import com.tomato.tomato_live.payment.PaymentProperties;
import com.tomato.tomato_live.security.JwtProperties;
import com.tomato.tomato_live.support.SupportProperties;
import com.tomato.tomato_live.tracking.TrackingProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;

@SpringBootApplication
@EnableConfigurationProperties({
		JwtProperties.class,
		RiderLocationProperties.class,
		DispatchProperties.class,
		TrackingProperties.class,
		PaymentProperties.class,
		SupportProperties.class
})
public class TomatoLiveApplication {

	public static void main(String[] args) {

		SpringApplication.run(TomatoLiveApplication.class, args);

		System.out.println("Hello World");
	}
}

// @SpringBootApplication
//This annotation combines three important annotations:

//1. @Configuration – allows the class to provide Spring configuration.
//2. @EnableAutoConfiguration – automatically configures components based on dependencies and settings.
//3. @ComponentScan – discovers Spring-managed components in the package and its subpackages.