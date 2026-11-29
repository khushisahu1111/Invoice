package com.invoicechecker.ai;

/** The AI call failed. The message is a short reason that is safe to show the clerk. */
public class AiException extends RuntimeException {

	public AiException(String reason) {
		super(reason);
	}
}
