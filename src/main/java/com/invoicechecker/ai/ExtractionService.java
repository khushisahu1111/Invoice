package com.invoicechecker.ai;

import java.util.ArrayList;
import java.util.List;

import org.springframework.stereotype.Service;

import com.invoicechecker.model.DocumentType;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.Field;
import com.invoicechecker.model.LineItem;
import com.invoicechecker.web.FileGuard.GuardedFile;

/** Sends the file to the AI and cleans up the answer (BACKEND_SPEC §1.4). */
@Service
public class ExtractionService {

	private final GeminiClient gemini;

	public ExtractionService(GeminiClient gemini) {
		this.gemini = gemini;
	}

	public Extraction extract(GuardedFile file) {
		return clean(gemini.extract(file.mimeType(), file.bytes()));
	}

	/**
	 * Trims all strings, turns "" into null, replaces a null Field with an empty LOW one,
	 * a null list with an empty list, and a null documentType with OTHER.
	 */
	static Extraction clean(Extraction e) {
		List<LineItem> lines = new ArrayList<>();
		if (e.lineItems() != null) {
			for (LineItem li : e.lineItems()) {
				if (li != null) {
					lines.add(new LineItem(str(li.description()), str(li.quantity()), str(li.unitPrice()),
							str(li.vatRate()), str(li.lineTotal()), li.confidence(), false));
				}
			}
		}
		List<String> notes = new ArrayList<>();
		if (e.aiNotes() != null) {
			for (String n : e.aiNotes()) {
				String s = str(n);
				if (s != null) {
					notes.add(s);
				}
			}
		}
		return new Extraction(
				e.documentType() == null ? DocumentType.OTHER : e.documentType(),
				e.multipleInvoices(),
				field(e.vendorName()), field(e.vendorAddress()), field(e.vendorVatNumber()),
				field(e.customerName()),
				field(e.invoiceNumber()), field(e.purchaseOrderNumber()),
				field(e.invoiceDate()), field(e.dueDate()),
				field(e.currency()),
				field(e.subtotal()), field(e.vatAmount()), field(e.total()),
				lines,
				notes);
	}

	private static Field field(Field f) {
		if (f == null) {
			return Field.missing();
		}
		// The AI never sets "edited".
		return new Field(str(f.value()), f.confidence(), str(f.sourceText()), false);
	}

	private static String str(String s) {
		if (s == null) {
			return null;
		}
		String t = s.trim();
		return t.isEmpty() ? null : t;
	}
}
