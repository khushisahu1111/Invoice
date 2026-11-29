package com.invoicechecker.controller;

import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.invoicechecker.ai.ExtractionService;
import com.invoicechecker.check.InvoiceCheckService;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.InvoiceResult;
import com.invoicechecker.web.FileGuard;
import com.invoicechecker.web.FileGuard.GuardedFile;

@RestController
@RequestMapping("/api")
public class InvoiceController {

	private static final Logger log = LoggerFactory.getLogger(InvoiceController.class);

	private final FileGuard fileGuard;
	private final ExtractionService extractionService;
	private final InvoiceCheckService invoiceCheckService;

	public InvoiceController(FileGuard fileGuard, ExtractionService extractionService,
			InvoiceCheckService invoiceCheckService) {
		this.fileGuard = fileGuard;
		this.extractionService = extractionService;
		this.invoiceCheckService = invoiceCheckService;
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

}
