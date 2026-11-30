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
import com.invoicechecker.model.Explanation;
import com.invoicechecker.model.Extraction;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Plain REST calls to Gemini generateContent. The API key goes in the x-goog-api-key header only.
 * Logs only model, purpose, mime type, byte size, HTTP status and duration, never invoice content.
 */
@Component
public class GeminiClient {

	private static final Logger log = LoggerFactory.getLogger(GeminiClient.class);
	private static final String NETWORK_ERROR = "could not reach the AI service";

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

	/** Reads an invoice file into an Extraction. */
	public Extraction extract(String mimeType, byte[] bytes) {
		Map<String, Object> filePart = Map.of("inline_data", Map.of(
				"mime_type", mimeType,
				"data", Base64.getEncoder().encodeToString(bytes)));
		String text = generate("extract", List.of(Map.of("text", ExtractionPrompt.TEXT), filePart),
				ExtractionSchema.SCHEMA, mimeType, bytes.length);
		return parse(text, Extraction.class);
	}

	/** Writes the clerk-facing explanation from a text-only prompt (no file is sent). */
	public Explanation explain(String prompt) {
		String text = generate("explain", List.of(Map.of("text", prompt)), ExplanationSchema.SCHEMA, "text/plain",
				prompt.length());
		return parse(text, Explanation.class);
	}

	private String generate(String purpose, List<Map<String, Object>> parts, Map<String, Object> schema,
			String mimeType, int size) {
		String apiKey = config.apiKey();
		if (apiKey == null || apiKey.isBlank()) {
			throw new AiNotConfiguredException();
		}
		Map<String, Object> body = Map.of(
				"contents", List.of(Map.of("role", "user", "parts", parts)),
				"generationConfig", Map.of(
						"temperature", 0,
						"responseMimeType", "application/json",
						"responseSchema", schema));
		String requestJson = mapper.writeValueAsString(body);

		HttpResult result;
		try {
			result = post(apiKey, requestJson, purpose, mimeType, size);
		}
		catch (AiException e) {
			if (!NETWORK_ERROR.equals(e.getMessage())) {
				throw e; // timeouts are not retried
			}
			sleep(2000); // a dropped connection is retried once, like a 500/503
			result = post(apiKey, requestJson, purpose, mimeType, size);
		}
		if (result.status() == 500 || result.status() == 503) {
			sleep(2000);
			result = post(apiKey, requestJson, purpose, mimeType, size);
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
		return answerText(result.body());
	}

	private record HttpResult(int status, String body) {
	}

	private HttpResult post(String apiKey, String requestJson, String purpose, String mimeType, int size) {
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
			log.info("Gemini call: purpose={} model={} mime={} bytes={} status={} durationMs={}",
					purpose, config.model(), mimeType, size, r.status(), elapsedMs(start));
			return r;
		}
		catch (ResourceAccessException e) {
			boolean timeout = isTimeout(e);
			log.warn("Gemini call failed: purpose={} model={} mime={} bytes={} {} durationMs={}",
					purpose, config.model(), mimeType, size, timeout ? "timeout" : "network error", elapsedMs(start));
			throw new AiException(timeout ? "timed out" : NETWORK_ERROR);
		}
	}

	private String answerText(String body) {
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
		return text.toString();
	}

	private <T> T parse(String text, Class<T> type) {
		try {
			return mapper.readValue(text, type);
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
