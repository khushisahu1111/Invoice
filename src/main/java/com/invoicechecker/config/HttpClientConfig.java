package com.invoicechecker.config;

import java.net.http.HttpClient;
import java.time.Duration;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

@Configuration
@EnableConfigurationProperties(AppProperties.class)
public class HttpClientConfig {

	/** RestClient for the Gemini API, with the read timeout from app.gemini.timeout-seconds. */
	@Bean
	public RestClient geminiRestClient(AppProperties props) {
		HttpClient httpClient = HttpClient.newBuilder()
				.connectTimeout(Duration.ofSeconds(10))
				.build();
		JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
		factory.setReadTimeout(Duration.ofSeconds(props.gemini().timeoutSeconds()));
		return RestClient.builder()
				.requestFactory(factory)
				.baseUrl(props.gemini().baseUrl())
				.build();
	}
}
