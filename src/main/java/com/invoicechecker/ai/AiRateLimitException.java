package com.invoicechecker.ai;

/** Gemini answered HTTP 429 (free tier limit). */
public class AiRateLimitException extends AiException {

	public AiRateLimitException() {
		super("rate limited");
	}
}
