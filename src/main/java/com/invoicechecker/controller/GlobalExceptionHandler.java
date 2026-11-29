package com.invoicechecker.controller;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import com.invoicechecker.ai.AiException;
import com.invoicechecker.ai.AiNotConfiguredException;
import com.invoicechecker.ai.AiRateLimitException;
import com.invoicechecker.check.ConfirmBlockedException;
import com.invoicechecker.web.BadRequestException;

/** Turns exceptions into {"error": "..."} JSON. Never logs invoice content. */
@RestControllerAdvice
public class GlobalExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	@ExceptionHandler(BadRequestException.class)
	public ResponseEntity<Map<String, Object>> badRequest(BadRequestException e) {
		return error(HttpStatus.BAD_REQUEST, e.getMessage());
	}

	@ExceptionHandler({ MethodArgumentNotValidException.class, HttpMessageNotReadableException.class })
	public ResponseEntity<Map<String, Object>> invalidBody(Exception e) {
		return error(HttpStatus.BAD_REQUEST, "Invalid request body");
	}

	@ExceptionHandler(MaxUploadSizeExceededException.class)
	public ResponseEntity<Map<String, Object>> tooBig(MaxUploadSizeExceededException e) {
		return error(HttpStatus.CONTENT_TOO_LARGE, "File is larger than 10 MB");
	}

	@ExceptionHandler(AiRateLimitException.class)
	public ResponseEntity<Map<String, Object>> rateLimited(AiRateLimitException e) {
		return error(HttpStatus.TOO_MANY_REQUESTS,
				"The AI service is busy (free tier limit). Wait a minute and try again.");
	}

	@ExceptionHandler(AiNotConfiguredException.class)
	public ResponseEntity<Map<String, Object>> notConfigured(AiNotConfiguredException e) {
		return error(HttpStatus.SERVICE_UNAVAILABLE, "AI is not configured: set GEMINI_API_KEY");
	}

	@ExceptionHandler(AiException.class)
	public ResponseEntity<Map<String, Object>> aiFailed(AiException e) {
		log.warn("AI extraction failed: {}", e.getMessage());
		return error(HttpStatus.BAD_GATEWAY, "The AI could not read this file: " + e.getMessage());
	}

	@ExceptionHandler(ConfirmBlockedException.class)
	public ResponseEntity<Map<String, Object>> confirmBlocked(ConfirmBlockedException e) {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", e.getMessage(), "result", e.getResult()));
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<Map<String, Object>> unexpected(Exception e) {
		// Spring's own errors (e.g. 404 not found, 405 wrong method) keep their status (agreed deviation).
		if (e instanceof ErrorResponse er) {
			HttpStatus status = HttpStatus.resolve(er.getStatusCode().value());
			if (status != null && status.is4xxClientError()) {
				return error(status, status.getReasonPhrase());
			}
		}
		log.error("Unexpected error", e);
		return error(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong. Please try again.");
	}

	private static ResponseEntity<Map<String, Object>> error(HttpStatus status, String message) {
		return ResponseEntity.status(status).body(Map.of("error", message));
	}
}
