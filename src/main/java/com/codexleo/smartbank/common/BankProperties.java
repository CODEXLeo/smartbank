package com.codexleo.smartbank.common;

import java.time.ZoneId;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Bank-wide settings. The time zone decides where a statement day starts and ends:
 * a customer in Kolkata expects "1 December" to mean 1 December in IST, not in UTC.
 */
@ConfigurationProperties(prefix = "smartbank")
public record BankProperties(ZoneId timeZone) {

    public BankProperties {
        if (timeZone == null) {
            timeZone = ZoneId.of("Asia/Kolkata");
        }
    }
}
