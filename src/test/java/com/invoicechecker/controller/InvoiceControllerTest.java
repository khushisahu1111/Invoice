package com.invoicechecker.controller;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.invoicechecker.TestExtractions;
import com.invoicechecker.ai.AiException;
import com.invoicechecker.ai.AiNotConfiguredException;
import com.invoicechecker.ai.AiRateLimitException;
import com.invoicechecker.ai.ExtractionService;
import com.invoicechecker.check.InvoiceCheckService;
import com.invoicechecker.check.StatusService;
import com.invoicechecker.check.ValidationService;
import com.invoicechecker.web.FileGuard;

import tools.jackson.databind.json.JsonMapper;

@WebMvcTest(InvoiceController.class)
@Import({ FileGuard.class, InvoiceCheckService.class, ValidationService.class, StatusService.class,
		InvoiceControllerTest.FixedClock.class })
class InvoiceControllerTest {

	@TestConfiguration
	static class FixedClock {
		@Bean
		@Primary
		Clock testClock() {
			return Clock.fixed(Instant.parse("2026-11-29T12:00:00Z"), ZoneId.of("Europe/London"));
		}
	}

	private static final byte[] PDF = "%PDF-1.7 fake".getBytes(StandardCharsets.US_ASCII);

	@Autowired
	private MockMvc mvc;

	@Autowired
	private JsonMapper json;

	@MockitoBean
	private ExtractionService extractionService;

	private static MockMultipartFile pdf() {
		return new MockMultipartFile("file", "invoice.pdf", "application/pdf", PDF);
	}

	// ---- extract ----

	@Test
	void extractHappyPath() throws Exception {
		when(extractionService.extract(any())).thenReturn(TestExtractions.clean().build());

		mvc.perform(multipart("/api/invoices/extract").file(pdf()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.fileName").value("invoice.pdf"))
				.andExpect(jsonPath("$.status").value("READY"))
				.andExpect(jsonPath("$.checks", hasSize(0)))
				.andExpect(jsonPath("$.duplicates", hasSize(0)))
				.andExpect(jsonPath("$.extraction.invoiceNumber.value").value("INV-0042"))
				.andExpect(jsonPath("$.processingMs").isNumber());
	}

	@Test
	void extractRunsTheChecks() throws Exception {
		when(extractionService.extract(any())).thenReturn(TestExtractions.clean().withTotal("125.00").build());

		mvc.perform(multipart("/api/invoices/extract").file(pdf()))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("BLOCKED"))
				.andExpect(jsonPath("$.checks[0].code").value("TOTAL_MISMATCH"));
	}

	@Test
	void extractRejectsNonInvoiceFile() throws Exception {
		MockMultipartFile text = new MockMultipartFile("file", "notes.txt", "text/plain",
				"hello".getBytes(StandardCharsets.US_ASCII));

		mvc.perform(multipart("/api/invoices/extract").file(text))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("Only PDF, PNG, JPEG or WEBP files are supported"));
		verify(extractionService, never()).extract(any());
	}

	@Test
	void extractWithoutFileIs400() throws Exception {
		mvc.perform(multipart("/api/invoices/extract"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("Please choose a file"));
	}

	@Test
	void extractAiRateLimitIs429() throws Exception {
		when(extractionService.extract(any())).thenThrow(new AiRateLimitException());

		mvc.perform(multipart("/api/invoices/extract").file(pdf()))
				.andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.error")
						.value("The AI service is busy (free tier limit). Wait a minute and try again."));
	}

	@Test
	void extractAiNotConfiguredIs503() throws Exception {
		when(extractionService.extract(any())).thenThrow(new AiNotConfiguredException());

		mvc.perform(multipart("/api/invoices/extract").file(pdf()))
				.andExpect(status().isServiceUnavailable())
				.andExpect(jsonPath("$.error").value("AI is not configured: set GEMINI_API_KEY"));
	}

	@Test
	void extractAiFailureIs502() throws Exception {
		when(extractionService.extract(any())).thenThrow(new AiException("timed out"));

		mvc.perform(multipart("/api/invoices/extract").file(pdf()))
				.andExpect(status().isBadGateway())
				.andExpect(jsonPath("$.error").value("The AI could not read this file: timed out"));
	}

	// ---- validate ----

	@Test
	void validateRunsChecksWithoutCallingTheAi() throws Exception {
		String body = json.writeValueAsString(TestExtractions.clean().withTotal("125.00").build());

		mvc.perform(post("/api/invoices/validate").param("fileName", "invoice.pdf")
						.contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.fileName").value("invoice.pdf"))
				.andExpect(jsonPath("$.status").value("BLOCKED"))
				.andExpect(jsonPath("$.checks[0].code").value("TOTAL_MISMATCH"))
				.andExpect(jsonPath("$.processingMs").doesNotExist());
		verify(extractionService, never()).extract(any());
	}

	@Test
	void validateCleanInvoiceIsReady() throws Exception {
		String body = json.writeValueAsString(TestExtractions.clean().build());

		mvc.perform(post("/api/invoices/validate").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("READY"));
	}

	@Test
	void validateAcceptsJsonWithoutEditedFlags() throws Exception {
		// A hand-written body: no "edited", no "multipleInvoices", no line items.
		String body = """
				{"documentType":"INVOICE",
				 "vendorName":{"value":"ACME Ltd","confidence":"HIGH"},
				 "invoiceNumber":{"value":"42","confidence":"HIGH"},
				 "invoiceDate":{"value":"2026-11-16","confidence":"HIGH"},
				 "subtotal":{"value":"100.00","confidence":"HIGH"},
				 "vatAmount":{"value":"20.00","confidence":"HIGH"},
				 "total":{"value":"125.00","confidence":"HIGH"}}
				""";

		mvc.perform(post("/api/invoices/validate").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("BLOCKED"))
				.andExpect(jsonPath("$.checks[0].code").value("TOTAL_MISMATCH"));
	}

	@Test
	void validateInvalidJsonIs400() throws Exception {
		mvc.perform(post("/api/invoices/validate").contentType(MediaType.APPLICATION_JSON).content("{not json"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("Invalid request body"));
	}
}
