package com.invoicechecker.ai;

import java.net.SocketTimeoutException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import com.invoicechecker.config.AppProperties;
import com.invoicechecker.model.Extraction;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plain REST call to Gemini generateContent. The API key goes in the x-goog-api-key header only.
 * Logs only model, mime type, byte size, HTTP status and duration, never invoice content.
 */
@Component
public class GeminiClient {

	private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);

	private final RestClient restClient;
	private final AppProperties.Gemini config;
	private final JsonMapper mapper = JsonMapper.builder()
			.disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
			// Jackson 3 enables this by default; the AI never sends "edited", so it must default to false.
			.disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
			.enable(MapperFeature.ACCEPT_CASE_INSENSITIVE_ENUMS)
			.build();

	public GeminiClient(RestClient geminiRestClient, AppProperties props) {
		this.restClient = geminiRestClient;
		this.config = props.gemini();
	}

	public Extraction extract(String mimeType, byte[] bytes) {
		String apiKey = config.apiKey();
		if (apiKey == null || apiKey.isBlank()) {
			throw new AiNotConfiguredException();
		}
		String requestJson = mapper.writeValueAsString(requestBody(mimeType, bytes));

		HttpResult result = post(apiKey, requestJson, mimeType, bytes.length);
		if (result.status() == 500 || result.status() == 503) {
			sleep(2000);
			result = post(apiKey, requestJson, mimeType, bytes.length);
		}

		int code = result.status();
		if (code == 429) {
			throw new AiRateLimitException();
		}
		if (code == 404) {
			throw new AiException("model not found, check GEMINI_MODEL");
		}
		if (code == 500 || code == 503) {
			throw new AiException("the AI service had an error (HTTP " + code + ")");
		}
		if (code < 200 || code >= 300) {
			throw new AiException("HTTP " + code);
		}
		return parse(result.body());
	}

	private Map<String, Object> requestBody(String mimeType, byte[] bytes) {
		Map<String, Object> filePart = Map.of("inline_data", Map.of(
				"mime_type", mimeType,
				"data", Base64.getEncoder().encodeToString(bytes)));
		return Map.of(
				"contents", List.of(Map.of(
						"role", "user",
						"parts", List.of(Map.of("text", ExtractionPrompt.TEXT), filePart))),
				"generationConfig", Map.of(
						"temperature", 0,
						"responseMimeType", "application/json",
						"responseSchema", ExtractionSchema.SCHEMA));
	}

	private record HttpResult(int status, String body) {
	}

	private HttpResult post(String apiKey, String requestJson, String mimeType, int size) {
		long start = System.nanoTime();
		try {
			HttpResult r = restClient.post()
					.uri("/models/{model}:generateContent", config.model())
					.header("x-goog-api-key", apiKey)
					.contentType(MediaType.APPLICATION_JSON)
					.body(requestJson)
					.exchange((request, response) -> new HttpResult(
							response.getStatusCode().value(),
							new String(response.getBody().readAllBytes(), StandardCharsets.UTF_8)));
			log.info("Gemini call: model={} mime={} bytes={} status={} durationMs={}",
					config.model(), mimeType, size, r.status(), elapsedMs(start));
			return r;
		}
		catch (ResourceAccessException e) {
			boolean timeout = isTimeout(e);
			log.warn("Gemini call failed: model={} mime={} bytes={} {} durationMs={}",
					config.model(), mimeType, size, timeout ? "timeout" : "network error", elapsedMs(start));
			throw new AiException(timeout ? "timed out" : "could not reach the AI service");
		}
	}

	private Extraction parse(String body) {
		JsonNode root;
		try {
			root = mapper.readTree(body);
		}
		catch (JacksonException e) {
			throw new AiException("unreadable response");
		}
		JsonNode blockReason = root.path("promptFeedback").path("blockReason");
		if (blockReason.isString() && !blockReason.asString().isBlank()) {
			throw new AiException("the AI refused the file (" + blockReason.asString() + ")");
		}
		JsonNode candidates = root.path("candidates");
		if (!candidates.isArray() || candidates.isEmpty()) {
			throw new AiException("no answer was returned");
		}
		StringBuilder text = new StringBuilder();
		for (JsonNode part : candidates.get(0).path("content").path("parts")) {
			JsonNode t = part.path("text");
			if (t.isString()) {
				text.append(t.asString());
			}
		}
		if (text.isEmpty()) {
			throw new AiException("no answer was returned");
		}
		try {
			return mapper.readValue(text.toString(), Extraction.class);
		}
		catch (JacksonException e) {
			throw new AiException("the answer was not valid JSON");
		}
	}

	private static boolean isTimeout(Throwable e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof HttpTimeoutException || t instanceof SocketTimeoutException) {
				return true;
			}
		}
		return false;
	}

	private static long elapsedMs(long startNanos) {
		return (System.nanoTime() - startNanos) / 1_000_000;
	}

	private static void sleep(long ms) {
		try {
			Thread.sleep(ms);
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new AiException("interrupted");
		}
	}
}
