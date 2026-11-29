package com.invoicechecker.ai;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The JSON schema sent to Gemini as responseSchema, loaded once from extraction-schema.json. */
public final class ExtractionSchema {

	public static final Map<String, Object> SCHEMA = load();

	private ExtractionSchema() {
	}

	private static Map<String, Object> load() {
		try (InputStream in = ExtractionSchema.class.getResourceAsStream("/extraction-schema.json")) {
			if (in == null) {
				throw new IllegalStateException("extraction-schema.json not found on the classpath");
			}
			return JsonMapper.builder().build().readValue(in, new TypeReference<Map<String, Object>>() {
			});
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
