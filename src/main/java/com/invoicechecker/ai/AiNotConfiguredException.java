package com.invoicechecker.ai;

/** GEMINI_API_KEY is empty. Thrown before any HTTP call. */
public class AiNotConfiguredException extends RuntimeException {

	public AiNotConfiguredException() {
		super("AI is not configured: set GEMINI_API_KEY");
	}
}
