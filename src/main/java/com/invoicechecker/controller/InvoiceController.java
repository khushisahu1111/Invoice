package com.invoicechecker.controller;

import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.invoicechecker.ai.ExplanationService;
import com.invoicechecker.ai.ExtractionService;
import com.invoicechecker.check.InvoiceCheckService;
import com.invoicechecker.model.ConfirmRequest;
import com.invoicechecker.model.ConfirmedInvoice;
import com.invoicechecker.model.DisapproveRequest;
import com.invoicechecker.model.ExplainRequest;
import com.invoicechecker.model.Explanation;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.InvoiceResult;
import com.invoicechecker.store.InvoiceStore;
import com.invoicechecker.web.FileGuard;
import com.invoicechecker.web.FileGuard.GuardedFile;

import jakarta.validation.Valid;

@RestController
@RequestMapping("/api")
public class InvoiceController {

	private static final Logger log = LoggerFactory.getLogger(InvoiceController.class);

	private final FileGuard fileGuard;
	private final ExtractionService extractionService;
	private final InvoiceCheckService invoiceCheckService;
	private final InvoiceStore store;
	private final ExplanationService explanationService;

	public InvoiceController(FileGuard fileGuard, ExtractionService extractionService,
			InvoiceCheckService invoiceCheckService, InvoiceStore store, ExplanationService explanationService) {
		this.fileGuard = fileGuard;
		this.extractionService = extractionService;
		this.invoiceCheckService = invoiceCheckService;
		this.store = store;
		this.explanationService = explanationService;
	}

	@GetMapping("/health")
	public Map<String, String> health() {
		return Map.of("status", "ok");
	}

	/** Reads the invoice with the AI, then runs the checks. Nothing is saved. */
	@PostMapping(path = "/invoices/extract", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	public InvoiceResult extract(@RequestPart(name = "file", required = false) MultipartFile file) {
		GuardedFile guarded = fileGuard.check(file);
		long start = System.nanoTime();
		Extraction extraction = extractionService.extract(guarded);
		long processingMs = (System.nanoTime() - start) / 1_000_000;
		InvoiceResult result = invoiceCheckService.run(guarded.fileName(), extraction, processingMs);
		log.info("Extracted: file={} bytes={} mime={} processingMs={} status={}",
				guarded.fileName(), guarded.bytes().length, guarded.mimeType(), processingMs, result.status());
		return result;
	}

	/** Re-runs the checks on a (possibly clerk-edited) extraction. No AI call. Nothing is saved. */
	@PostMapping(path = "/invoices/validate", consumes = MediaType.APPLICATION_JSON_VALUE)
	public InvoiceResult validate(@RequestBody Extraction extraction,
			@RequestParam(name = "fileName", required = false) String fileName) {
		return invoiceCheckService.run(fileName, extraction, null);
	}

	/** Re-checks on the server, applies the confirm rules, and saves. 400 / 409 if the rules say no. */
	@PostMapping(path = "/invoices/confirm", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<ConfirmedInvoice> confirm(@Valid @RequestBody ConfirmRequest request) {
		ConfirmedInvoice saved = invoiceCheckService.confirm(request);
		log.info("Confirmed: file={} status={} acknowledged={} override={}",
				request.fileName(), saved.statusAtConfirm(), saved.acknowledged(), saved.overrideReason() != null);
		return ResponseEntity.status(HttpStatus.CREATED).body(saved);
	}

	/**
	 * A plain-language explanation of the result for the clerk, written by the AI. The checks are re-run on the
	 * server first; the AI explains them and never decides. No file is sent, only the extracted values and checks.
	 */
	@PostMapping(path = "/invoices/explain", consumes = MediaType.APPLICATION_JSON_VALUE)
	public Explanation explain(@Valid @RequestBody ExplainRequest request) {
		long start = System.nanoTime();
		Explanation explanation = explanationService.explain(request.extraction(), request.fileName());
		log.info("Explained: file={} points={} durationMs={}", request.fileName(), explanation.points().size(),
				(System.nanoTime() - start) / 1_000_000);
		return explanation;
	}

	/** The clerk rejects the invoice, with a reason. Always allowed; 400 if the reason is too short. */
	@PostMapping(path = "/invoices/disapprove", consumes = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<ConfirmedInvoice> disapprove(@Valid @RequestBody DisapproveRequest request) {
		ConfirmedInvoice saved = invoiceCheckService.disapprove(request);
		log.info("Disapproved: file={} status={}", request.fileName(), saved.statusAtConfirm());
		return ResponseEntity.status(HttpStatus.CREATED).body(saved);
	}

	/** The 50 most recent decisions (approved and disapproved), newest first. */
	@GetMapping("/invoices")
	public List<ConfirmedInvoice> history() {
		return store.findRecent(50);
	}

}
