package com.invoicechecker.controller;

import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.web.servlet.ResultActions;

import com.invoicechecker.TestExtractions;
import com.invoicechecker.ai.AiException;
import com.invoicechecker.ai.AiNotConfiguredException;
import com.invoicechecker.ai.AiRateLimitException;
import com.invoicechecker.ai.ExplanationService;
import com.invoicechecker.ai.ExtractionService;
import com.invoicechecker.model.Explanation;
import com.invoicechecker.check.DuplicateService;
import com.invoicechecker.check.InvoiceCheckService;
import com.invoicechecker.check.StatusService;
import com.invoicechecker.check.ValidationService;
import com.invoicechecker.model.Confidence;
import com.invoicechecker.model.ConfirmedInvoice;
import com.invoicechecker.model.Decision;
import com.invoicechecker.model.DocumentType;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.Status;
import com.invoicechecker.store.InvoiceStore;
import com.invoicechecker.web.FileGuard;

import tools.jackson.databind.json.JsonMapper;

@WebMvcTest(InvoiceController.class)
@Import({ FileGuard.class, InvoiceCheckService.class, ValidationService.class, StatusService.class,
		DuplicateService.class, InvoiceControllerTest.FixedClock.class })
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

	@MockitoBean
	private InvoiceStore store;

	@MockitoBean
	private ExplanationService explanationService;

	@BeforeEach
	void saveReturnsTheInvoiceWithAnId() {
		when(store.save(any())).thenAnswer(inv -> {
			ConfirmedInvoice i = inv.getArgument(0);
			return new ConfirmedInvoice("saved-1", i.vendorName(), i.vendorKey(), i.invoiceNumber(),
					i.invoiceNumberKey(), i.invoiceDate(), i.total(), i.currency(), i.statusAtConfirm(),
					i.checkCodes(), i.acknowledged(), i.overrideReason(), i.fileName(), i.confirmedAt(),
					i.decision(), i.disapprovalReason());
		});
	}

	/** Sample 01 as already confirmed on 12 Nov 2026. */
	private static ConfirmedInvoice confirmedSample01() {
		return new ConfirmedInvoice("old-1", "Northbridge Office Supplies Ltd", "northbridge office supplies",
				"INV-0042", "42", "2026-11-16", "300.00", "GBP", Status.READY, List.of(), false, null,
				"01_clean_digital.pdf", Instant.parse("2026-11-12T10:00:00Z"), Decision.APPROVED, null);
	}

	private ResultActions disapprove(Extraction e, String reason) throws Exception {
		Map<String, Object> body = new HashMap<>();
		body.put("extraction", e);
		body.put("fileName", "invoice.pdf");
		body.put("reason", reason);
		return mvc.perform(post("/api/invoices/disapprove").contentType(MediaType.APPLICATION_JSON)
				.content(json.writeValueAsString(body)));
	}

	private String confirmBody(Extraction e, boolean acknowledged, String overrideReason) {
		Map<String, Object> body = new HashMap<>();
		body.put("extraction", e);
		body.put("fileName", "invoice.pdf");
		body.put("acknowledged", acknowledged);
		body.put("overrideReason", overrideReason);
		return json.writeValueAsString(body);
	}

	private ResultActions confirm(Extraction e, boolean acknowledged, String overrideReason) throws Exception {
		return mvc.perform(post("/api/invoices/confirm").contentType(MediaType.APPLICATION_JSON)
				.content(confirmBody(e, acknowledged, overrideReason)));
	}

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

	@Test
	void validateFindsDuplicates() throws Exception {
		when(store.findByVendorKey("northbridge office supplies")).thenReturn(List.of(confirmedSample01()));
		String body = json.writeValueAsString(TestExtractions.clean()
				.withInvoiceNumber(TestExtractions.high("42"))
				.withVendorName(TestExtractions.high("Northbridge Office Supplies Limited")).build());

		mvc.perform(post("/api/invoices/validate").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.status").value("BLOCKED"))
				.andExpect(jsonPath("$.checks[0].code").value("DUPLICATE_EXACT"))
				.andExpect(jsonPath("$.duplicates[0].id").value("old-1"))
				.andExpect(jsonPath("$.duplicates[0].matchType").value("EXACT"));
	}

	// ---- confirm ----

	@Test
	void confirmReadyIs201AndSaves() throws Exception {
		confirm(TestExtractions.clean().build(), false, null)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.id").value("saved-1"))
				.andExpect(jsonPath("$.statusAtConfirm").value("READY"))
				.andExpect(jsonPath("$.vendorKey").value("northbridge office supplies"))
				.andExpect(jsonPath("$.invoiceNumberKey").value("42"))
				.andExpect(jsonPath("$.total").value("300.00"))
				.andExpect(jsonPath("$.invoiceDate").value("2026-11-16"))
				.andExpect(jsonPath("$.fileName").value("invoice.pdf"))
				.andExpect(jsonPath("$.overrideReason").doesNotExist())
				.andExpect(jsonPath("$.confirmedAt").value("2026-11-29T12:00:00Z"));
		verify(store).save(any());
	}

	@Test
	void confirmReviewWithoutAcknowledgementIs400() throws Exception {
		Extraction review = TestExtractions.clean()
				.withTotal(TestExtractions.field("300.00", Confidence.MEDIUM, "£300.00", false)).build();

		confirm(review, false, null)
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error")
						.value("Tick the box to confirm you have checked the highlighted fields."));
		verify(store, never()).save(any());
	}

	@Test
	void confirmReviewWithAcknowledgementIs201() throws Exception {
		Extraction review = TestExtractions.clean()
				.withTotal(TestExtractions.field("300.00", Confidence.MEDIUM, "£300.00", false)).build();

		confirm(review, true, null)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.statusAtConfirm").value("REVIEW"))
				.andExpect(jsonPath("$.acknowledged").value(true))
				.andExpect(jsonPath("$.checkCodes[0]").value("LOW_CONFIDENCE"));
	}

	@Test
	void confirmDuplicateWithoutReasonIs409WithResult() throws Exception {
		when(store.findByVendorKey("northbridge office supplies")).thenReturn(List.of(confirmedSample01()));

		confirm(TestExtractions.clean().build(), true, "   ")
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.error")
						.value("Blocked invoices need an override reason (at least 10 characters)."))
				.andExpect(jsonPath("$.result.status").value("BLOCKED"))
				.andExpect(jsonPath("$.result.checks[0].code").value("DUPLICATE_EXACT"));
		verify(store, never()).save(any());
	}

	@Test
	void confirmDuplicateWithShortReasonIs409() throws Exception {
		when(store.findByVendorKey("northbridge office supplies")).thenReturn(List.of(confirmedSample01()));

		confirm(TestExtractions.clean().build(), false, "  too short  ") // 9 characters once trimmed
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.error")
						.value("Blocked invoices need an override reason (at least 10 characters)."));
		verify(store, never()).save(any());
	}

	@Test
	void confirmDuplicateWithReasonIs201() throws Exception {
		when(store.findByVendorKey("northbridge office supplies")).thenReturn(List.of(confirmedSample01()));

		confirm(TestExtractions.clean().build(), false, "  Supplier re-issued; checked with AP lead  ")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.statusAtConfirm").value("BLOCKED"))
				.andExpect(jsonPath("$.overrideReason").value("Supplier re-issued; checked with AP lead"))
				.andExpect(jsonPath("$.checkCodes[0]").value("DUPLICATE_EXACT"));
	}

	@Test
	void confirmNotAnInvoiceWithReasonIsStill409() throws Exception {
		Extraction letter = TestExtractions.clean().withDocumentType(DocumentType.OTHER).build();

		confirm(letter, true, "I really want to confirm this one")
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.error")
						.value("This invoice can't be confirmed until the blocking problems are fixed."))
				.andExpect(jsonPath("$.result.checks[0].code").value("NOT_AN_INVOICE"));
		verify(store, never()).save(any());
	}

	@Test
	void confirmIgnoresStatusSentByTheBrowser() throws Exception {
		// The browser claims READY, but the totals don't add up: the server re-checks and blocks it.
		String body = """
				{"extraction": %s, "fileName": "invoice.pdf", "acknowledged": true, "status": "READY",
				 "checks": []}
				""".formatted(json.writeValueAsString(TestExtractions.clean().withTotal("999.00").build()));

		mvc.perform(post("/api/invoices/confirm").contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isConflict())
				.andExpect(jsonPath("$.result.checks[0].code").value("TOTAL_MISMATCH"));
		verify(store, never()).save(any());
	}

	@Test
	void confirmWithoutExtractionIs400() throws Exception {
		mvc.perform(post("/api/invoices/confirm").contentType(MediaType.APPLICATION_JSON)
						.content("{\"fileName\":\"x.pdf\",\"acknowledged\":true}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("Invalid request body"));
	}

	@Test
	void confirmRecordsTheDecisionAsApproved() throws Exception {
		confirm(TestExtractions.clean().build(), false, null)
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.decision").value("APPROVED"))
				.andExpect(jsonPath("$.disapprovalReason").doesNotExist());
	}

	// ---- disapprove ----

	@Test
	void disapproveReadyInvoiceIs201AndRecordsReason() throws Exception {
		disapprove(TestExtractions.clean().build(), "  Goods never delivered to the depot  ")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.id").value("saved-1"))
				.andExpect(jsonPath("$.decision").value("DISAPPROVED"))
				.andExpect(jsonPath("$.disapprovalReason").value("Goods never delivered to the depot"))
				.andExpect(jsonPath("$.statusAtConfirm").value("READY"))
				.andExpect(jsonPath("$.invoiceNumberKey").value("42"))
				.andExpect(jsonPath("$.confirmedAt").value("2026-11-29T12:00:00Z"));
		verify(store).save(any());
	}

	@Test
	void disapproveWorksEvenForAHardBlock() throws Exception {
		// A letter can never be approved, but the clerk can always disapprove it.
		Extraction letter = TestExtractions.clean().withDocumentType(DocumentType.OTHER).build();

		disapprove(letter, "This is a letter, not an invoice")
				.andExpect(status().isCreated())
				.andExpect(jsonPath("$.decision").value("DISAPPROVED"))
				.andExpect(jsonPath("$.statusAtConfirm").value("BLOCKED"))
				.andExpect(jsonPath("$.checkCodes[0]").value("NOT_AN_INVOICE"));
	}

	@Test
	void disapproveWithoutAProperReasonIs400() throws Exception {
		disapprove(TestExtractions.clean().build(), "  no  ")
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("Give a reason for disapproving (at least 10 characters)."));
		disapprove(TestExtractions.clean().build(), null)
				.andExpect(status().isBadRequest());
		verify(store, never()).save(any());
	}

	@Test
	void disapproveWithoutExtractionIs400() throws Exception {
		mvc.perform(post("/api/invoices/disapprove").contentType(MediaType.APPLICATION_JSON)
						.content("{\"fileName\":\"x.pdf\",\"reason\":\"long enough reason\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("Invalid request body"));
	}

	// ---- explain ----

	@Test
	void explainReturnsTheAiExplanation() throws Exception {
		when(explanationService.explain(any(), any())).thenReturn(new Explanation(
				"An office supplies invoice for GBP 300.00. All checks passed.",
				List.of(new Explanation.Point("Everything adds up", "INFO", "Lines, VAT and total agree.", "Glance at the total.")),
				List.of("Check the total matches the PDF.")));
		Map<String, Object> body = new HashMap<>();
		body.put("extraction", TestExtractions.clean().build());
		body.put("fileName", "invoice.pdf");

		mvc.perform(post("/api/invoices/explain").contentType(MediaType.APPLICATION_JSON)
						.content(json.writeValueAsString(body)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.summary").value("An office supplies invoice for GBP 300.00. All checks passed."))
				.andExpect(jsonPath("$.points[0].severity").value("INFO"))
				.andExpect(jsonPath("$.checklist[0]").value("Check the total matches the PDF."));
		verify(extractionService, never()).extract(any());
	}

	@Test
	void explainWithoutExtractionIs400() throws Exception {
		mvc.perform(post("/api/invoices/explain").contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("Invalid request body"));
	}

	@Test
	void explainWhenTheAiIsBusyIs429() throws Exception {
		when(explanationService.explain(any(), any())).thenThrow(new AiRateLimitException());
		Map<String, Object> body = new HashMap<>();
		body.put("extraction", TestExtractions.clean().build());

		mvc.perform(post("/api/invoices/explain").contentType(MediaType.APPLICATION_JSON)
						.content(json.writeValueAsString(body)))
				.andExpect(status().isTooManyRequests());
	}

	// ---- history ----

	@Test
	void historyReturnsTheFiftyMostRecent() throws Exception {
		when(store.findRecent(50)).thenReturn(List.of(confirmedSample01()));

		mvc.perform(get("/api/invoices"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$", hasSize(1)))
				.andExpect(jsonPath("$[0].invoiceNumber").value("INV-0042"))
				.andExpect(jsonPath("$[0].confirmedAt").value("2026-11-12T10:00:00Z"));
		verify(store).findRecent(50);
	}
}
