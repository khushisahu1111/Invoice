package com.invoicechecker.web;

/** Maps to HTTP 400 with this message. */
public class BadRequestException extends RuntimeException {

	public BadRequestException(String message) {
		super(message);
	}
}
