package com.tomato.tomato_live.payment;

import org.springframework.beans.factory.InitializingBean;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import java.util.Arrays;

/**
 * Fails application startup if the payment webhook secret is missing, or if a
 * production/validated runtime attempts to use the known dev/test default or a weak secret.
 */
@Component
public class PaymentWebhookSecretValidator implements InitializingBean {

    static final String DEV_TEST_DEFAULT_SECRET = "whsec_aiopen_r2_test";
    static final int MIN_PROD_SECRET_LENGTH = 32;

    private final PaymentProperties properties;
    private final Environment environment;

    public PaymentWebhookSecretValidator(PaymentProperties properties, Environment environment) {
        this.properties = properties;
        this.environment = environment;
    }

    @Override
    public void afterPropertiesSet() {
        validate(properties.getWebhookSecret(), environment);
    }

    static void validate(String secret, Environment environment) {
        if (secret == null || secret.isBlank()) {
            throw new IllegalStateException("PAYMENT_WEBHOOK_SECRET must be configured");
        }

        if (isProductionMode(environment)) {
            if (DEV_TEST_DEFAULT_SECRET.equals(secret.trim())) {
                throw new IllegalStateException(
                        "PAYMENT_WEBHOOK_SECRET must not use the development/test default in production"
                );
            }
            if (secret.trim().length() < MIN_PROD_SECRET_LENGTH) {
                throw new IllegalStateException(
                        "PAYMENT_WEBHOOK_SECRET must be at least " + MIN_PROD_SECRET_LENGTH + " characters in production"
                );
            }
        }
    }

    private static boolean isProductionMode(Environment environment) {
        boolean prodProfile = Arrays.stream(environment.getActiveProfiles())
                .anyMatch(p -> "prod".equalsIgnoreCase(p) || "production".equalsIgnoreCase(p));
        String ddlAuto = environment.getProperty("spring.jpa.hibernate.ddl-auto", "");
        return prodProfile || "validate".equalsIgnoreCase(ddlAuto);
    }
}
