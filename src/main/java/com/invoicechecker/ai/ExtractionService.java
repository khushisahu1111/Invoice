package com.invoicechecker.ai;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.invoicechecker.model.DocumentType;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.Field;
import com.invoicechecker.model.LineItem;
import com.invoicechecker.model.TaxLine;
import com.invoicechecker.web.FileGuard.GuardedFile;

/** Sends the file to the AI and cleans up the answer (BACKEND_SPEC §1.4, extended for the new fields). */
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
							str(li.vatRate()), str(li.lineTotal()), li.confidence(), false, str(li.discount())));
				}
			}
		}
		List<TaxLine> taxes = new ArrayList<>();
		if (e.taxLines() != null) {
			for (TaxLine t : e.taxLines()) {
				if (t != null && (str(t.amount()) != null || str(t.label()) != null)) {
					taxes.add(new TaxLine(str(t.label()), str(t.rate()), str(t.taxableAmount()), str(t.amount())));
				}
			}
		}
		Set<String> numbers = new LinkedHashSet<>();
		if (e.invoiceNumbersFound() != null) {
			for (String n : e.invoiceNumbersFound()) {
				String s = str(n);
				if (s != null) {
					numbers.add(s);
				}
			}
		}
		Field country = field(e.supplierCountry());
		if (country.value() != null) {
			country = new Field(country.value().toUpperCase(Locale.ROOT), country.confidence(), country.sourceText(), false);
		}
		Field currency = field(e.currency());
		if (currency.value() != null) {
			currency = new Field(currency.value().toUpperCase(Locale.ROOT), currency.confidence(), currency.sourceText(), false);
		}
		return new Extraction(
				e.documentType() == null ? DocumentType.OTHER : e.documentType(),
				e.multipleInvoices(),
				field(e.vendorName()), field(e.vendorAddress()), field(e.vendorVatNumber()),
				field(e.customerName()),
				field(e.invoiceNumber()), field(e.purchaseOrderNumber()),
				field(e.invoiceDate()), field(e.dueDate()),
				currency,
				field(e.subtotal()), field(e.vatAmount()), field(e.total()),
				lines,
				notes(e.aiNotes()),
				country,
				field(e.discount()), field(e.otherCharges()), field(e.roundingAdjustment()),
				taxes,
				e.pricesIncludeTax(),
				new ArrayList<>(numbers));
	}

	private static List<String> notes(List<String> in) {
		List<String> notes = new ArrayList<>();
		if (in != null) {
			for (String n : in) {
				String s = str(n);
				if (s != null) {
					notes.add(s);
				}
			}
		}
		return notes;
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
