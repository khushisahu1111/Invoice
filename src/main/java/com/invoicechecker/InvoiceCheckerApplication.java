package com.invoicechecker;

import java.time.Clock;
import java.time.ZoneId;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import com.invoicechecker.config.AppProperties;

@SpringBootApplication
@EnableConfigurationProperties(AppProperties.class)
public class InvoiceCheckerApplication {

	public static void main(String[] args) {
		SpringApplication.run(InvoiceCheckerApplication.class, args);
	}

	/** "Today" comes from this clock so tests can fix the date. */
	@Bean
	public Clock clock() {
		return Clock.system(ZoneId.of("Europe/London"));
	}

}
