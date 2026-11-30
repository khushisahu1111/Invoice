package com.invoicechecker.ai;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.Map;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/** The JSON schema for the clerk-facing explanation, loaded once from explanation-schema.json. */
public final class ExplanationSchema {

	public static final Map<String, Object> SCHEMA = load();

	private ExplanationSchema() {
	}

	private static Map<String, Object> load() {
		try (InputStream in = ExplanationSchema.class.getResourceAsStream("/explanation-schema.json")) {
			if (in == null) {
				throw new IllegalStateException("explanation-schema.json not found on the classpath");
			}
			return JsonMapper.builder().build().readValue(in, new TypeReference<Map<String, Object>>() {
			});
		}
		catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}
}
