package com.invoicechecker.config;

import java.math.BigDecimal;
import java.util.Map;

import org.springframework.boot.context.properties.ConfigurationProperties;

/** Binds the {@code app.*} properties from application.properties. */
@ConfigurationProperties("app")
public record AppProperties(
		Gemini gemini,
		Map<String, BigDecimal> highValueThresholds, // currency code → amount; currencies not listed: no check
		String homeCurrency,                         // optional; blank = no foreign-currency check
		int duplicateWindowDays,
		BigDecimal moneyTolerance) {

	public AppProperties {
		highValueThresholds = highValueThresholds == null ? Map.of() : Map.copyOf(highValueThresholds);
		homeCurrency = homeCurrency == null || homeCurrency.isBlank() ? null : homeCurrency.trim().toUpperCase();
	}

	public record Gemini(String apiKey, String model, String baseUrl, int timeoutSeconds) {
	}
}
