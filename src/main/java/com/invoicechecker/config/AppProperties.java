package com.invoicechecker.config;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Binds the {@code app.*} properties from application.properties. */
@ConfigurationProperties("app")
public record AppProperties(
		Gemini gemini,
		BigDecimal highValueThreshold,
		int duplicateWindowDays,
		BigDecimal moneyTolerance) {

	public record Gemini(String apiKey, String model, String baseUrl, int timeoutSeconds) {
	}
}
