package com.invoicechecker;

import java.util.ArrayList;
import java.util.List;

import com.invoicechecker.model.Confidence;
import com.invoicechecker.model.DocumentType;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.Field;
import com.invoicechecker.model.LineItem;
import com.invoicechecker.model.TaxLine;

/**
 * Builds a clean, valid invoice extraction (sample 01: Northbridge, INV-0042, £250 + £50 VAT = £300,
 * dated 16 Nov 2026, UK) with with... methods for changing one thing at a time.
 * Usage: {@code TestExtractions.clean().withTotal("125.00").build()}
 */
public final class TestExtractions {

	private DocumentType documentType = DocumentType.INVOICE;
	private boolean multipleInvoices = false;
	private Field vendorName = high("Northbridge Office Supplies Ltd");
	private Field vendorAddress = high("Unit 4, Canal Side Trading Estate, Northbridge NB3 7QT");
	private Field vendorVatNumber = high("GB 123 4567 89");
	private Field customerName = high("Riverton Borough Council");
	private Field invoiceNumber = high("INV-0042");
	private Field purchaseOrderNumber = high("PO-55120");
	private Field invoiceDate = new Field("2026-11-16", Confidence.HIGH, "16 November 2026", false);
	private Field dueDate = new Field("2026-12-16", Confidence.HIGH, "16 December 2026", false);
	private Field currency = new Field("GBP", Confidence.HIGH, "£", false);
	private Field subtotal = new Field("250.00", Confidence.HIGH, "£250.00", false);
	private Field vatAmount = new Field("50.00", Confidence.HIGH, "£50.00", false);
	private Field total = new Field("300.00", Confidence.HIGH, "£300.00", false);
	private List<LineItem> lineItems = new ArrayList<>(List.of(
			line("A4 copier paper, 80gsm, box of 5 reams", "10", "18.50", "185.00"),
			line("Laser toner cartridge, black (XL)", "1", "45.00", "45.00"),
			line("Ballpoint pens, blue, pack of 50", "4", "5.00", "20.00")));
	private List<String> aiNotes = new ArrayList<>();
	private Field supplierCountry = Field.missing();
	private Field discount = Field.missing();
	private Field otherCharges = Field.missing();
	private Field roundingAdjustment = Field.missing();
	private List<TaxLine> taxLines = new ArrayList<>();
	private Boolean pricesIncludeTax = null;
	private List<String> invoiceNumbersFound = new ArrayList<>(List.of("INV-0042"));

	private TestExtractions() {
	}

	public static TestExtractions clean() {
		return new TestExtractions();
	}

	/** A HIGH-confidence field whose source text is the value itself. */
	public static Field high(String value) {
		return new Field(value, Confidence.HIGH, value, false);
	}

	public static Field field(String value, Confidence confidence, String sourceText, boolean edited) {
		return new Field(value, confidence, sourceText, edited);
	}

	/** A HIGH-confidence 20% VAT line without a line discount. */
	public static LineItem line(String description, String qty, String unitPrice, String lineTotal) {
		return new LineItem(description, qty, unitPrice, "20", lineTotal, Confidence.HIGH, false, null);
	}

	/** A HIGH-confidence line with its own tax rate and an optional discount ("5.00" or "10%"). */
	public static LineItem line(String description, String qty, String unitPrice, String rate, String discount,
			String lineTotal) {
		return new LineItem(description, qty, unitPrice, rate, lineTotal, Confidence.HIGH, false, discount);
	}

	public static TaxLine tax(String label, String rate, String taxable, String amount) {
		return new TaxLine(label, rate, taxable, amount);
	}

	public TestExtractions withDocumentType(DocumentType v) { documentType = v; return this; }
	public TestExtractions withMultipleInvoices(boolean v) { multipleInvoices = v; return this; }
	public TestExtractions withVendorName(Field v) { vendorName = v; return this; }
	public TestExtractions withVendorVatNumber(Field v) { vendorVatNumber = v; return this; }
	public TestExtractions withInvoiceNumber(Field v) { invoiceNumber = v; return this; }
	public TestExtractions withInvoiceDate(Field v) { invoiceDate = v; return this; }
	public TestExtractions withDueDate(Field v) { dueDate = v; return this; }
	public TestExtractions withCurrency(Field v) { currency = v; return this; }
	public TestExtractions withSubtotal(Field v) { subtotal = v; return this; }
	public TestExtractions withVatAmount(Field v) { vatAmount = v; return this; }
	public TestExtractions withTotal(Field v) { total = v; return this; }
	public TestExtractions withLineItems(List<LineItem> v) { lineItems = new ArrayList<>(v); return this; }
	public TestExtractions withAiNotes(List<String> v) { aiNotes = new ArrayList<>(v); return this; }
	public TestExtractions withSupplierCountry(String v) { supplierCountry = v == null ? Field.missing() : high(v); return this; }
	public TestExtractions withDiscount(String v) { discount = v == null ? Field.missing() : high(v); return this; }
	public TestExtractions withOtherCharges(String v) { otherCharges = v == null ? Field.missing() : high(v); return this; }
	public TestExtractions withRounding(String v) { roundingAdjustment = v == null ? Field.missing() : high(v); return this; }
	public TestExtractions withTaxLines(List<TaxLine> v) { taxLines = new ArrayList<>(v); return this; }
	public TestExtractions withPricesIncludeTax(Boolean v) { pricesIncludeTax = v; return this; }
	public TestExtractions withInvoiceNumbersFound(List<String> v) { invoiceNumbersFound = new ArrayList<>(v); return this; }

	// Value-only shortcuts (HIGH confidence, source text = value)
	public TestExtractions withInvoiceDate(String v) { return withInvoiceDate(high(v)); }
	public TestExtractions withDueDate(String v) { return withDueDate(high(v)); }
	public TestExtractions withCurrency(String v) { return withCurrency(v == null ? Field.missing() : high(v)); }
	public TestExtractions withVendorVatNumber(String v) { return withVendorVatNumber(v == null ? Field.missing() : high(v)); }
	public TestExtractions withSubtotal(String v) { return withSubtotal(high(v)); }
	public TestExtractions withVatAmount(String v) { return withVatAmount(high(v)); }
	public TestExtractions withTotal(String v) { return withTotal(high(v)); }

	/** Sets subtotal, VAT and total in one go. */
	public TestExtractions withAmounts(String sub, String vat, String tot) {
		return withSubtotal(sub).withVatAmount(vat).withTotal(tot);
	}

	/** Replaces a field by its API name, e.g. "invoiceDate". */
	public TestExtractions with(String name, Field f) {
		switch (name) {
			case "vendorName" -> vendorName = f;
			case "vendorAddress" -> vendorAddress = f;
			case "vendorVatNumber" -> vendorVatNumber = f;
			case "customerName" -> customerName = f;
			case "invoiceNumber" -> invoiceNumber = f;
			case "purchaseOrderNumber" -> purchaseOrderNumber = f;
			case "invoiceDate" -> invoiceDate = f;
			case "dueDate" -> dueDate = f;
			case "currency" -> currency = f;
			case "subtotal" -> subtotal = f;
			case "vatAmount" -> vatAmount = f;
			case "total" -> total = f;
			case "discount" -> discount = f;
			case "otherCharges" -> otherCharges = f;
			case "roundingAdjustment" -> roundingAdjustment = f;
			default -> throw new IllegalArgumentException("Unknown field " + name);
		}
		return this;
	}

	public Extraction build() {
		return new Extraction(documentType, multipleInvoices, vendorName, vendorAddress, vendorVatNumber,
				customerName, invoiceNumber, purchaseOrderNumber, invoiceDate, dueDate, currency,
				subtotal, vatAmount, total, List.copyOf(lineItems), List.copyOf(aiNotes),
				supplierCountry, discount, otherCharges, roundingAdjustment, List.copyOf(taxLines), pricesIncludeTax,
				List.copyOf(invoiceNumbersFound));
	}
}
