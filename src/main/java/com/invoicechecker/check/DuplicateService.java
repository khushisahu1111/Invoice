package com.invoicechecker.check;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

import org.springframework.stereotype.Service;

import com.invoicechecker.config.AppProperties;
import com.invoicechecker.model.Check;
import com.invoicechecker.model.ConfirmedInvoice;
import com.invoicechecker.model.Decision;
import com.invoicechecker.model.DuplicateMatch;
import com.invoicechecker.model.Extraction;
import com.invoicechecker.model.Field;
import com.invoicechecker.model.MatchType;
import com.invoicechecker.model.Severity;
import com.invoicechecker.store.InvoiceStore;

/** Compares an extraction with confirmed invoices (BACKEND_SPEC §5.3). */
@Service
public class DuplicateService {

	public record DuplicateResult(List<Check> checks, List<DuplicateMatch> matches) {
	}

	private static final DateTimeFormatter CONFIRMED_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.UK);

	private final InvoiceStore store;
	private final int windowDays;
	private final Clock clock;

	public DuplicateService(InvoiceStore store, AppProperties props, Clock clock) {
		this.store = store;
		this.windowDays = props.duplicateWindowDays();
		this.clock = clock;
	}

	public DuplicateResult check(Extraction e) {
		String numberKey = Normalizer.invoiceNumberKey(val(e.invoiceNumber()));
		String vendorKey = Normalizer.vendorKey(val(e.vendorName()));
		Optional<BigDecimal> total = Money.parse(val(e.total()));
		Optional<LocalDate> invoiceDate = DateParsing.parseIso(val(e.invoiceDate()));
		String currency = val(e.currency());

		Map<String, ConfirmedInvoice> candidates = new LinkedHashMap<>();
		if (vendorKey != null) {
			store.findByVendorKey(vendorKey).forEach(c -> candidates.putIfAbsent(c.id(), c));
		}
		if (numberKey != null) {
			store.findByInvoiceNumberKey(numberKey).forEach(c -> candidates.putIfAbsent(c.id(), c));
		}

		List<Check> checks = new ArrayList<>();
		List<DuplicateMatch> matches = new ArrayList<>();
		for (ConfirmedInvoice c : candidates.values()) {
			boolean sameNumber = numberKey != null && numberKey.equals(c.invoiceNumberKey());
			boolean sameVendor = vendorKey != null && vendorKey.equals(c.vendorKey());
			Optional<BigDecimal> theirTotal = Money.parse(c.total());
			boolean sameCurrency = currency == null || c.currency() == null || currency.equalsIgnoreCase(c.currency());
			boolean sameTotal = sameCurrency && total.isPresent() && theirTotal.isPresent()
					&& total.get().compareTo(theirTotal.get()) == 0;
			Optional<LocalDate> theirDate = DateParsing.parseIso(c.invoiceDate());
			boolean bothDates = invoiceDate.isPresent() && theirDate.isPresent();
			boolean sameDate = bothDates && invoiceDate.get().equals(theirDate.get());
			boolean withinWindow = bothDates
					&& Math.abs(ChronoUnit.DAYS.between(theirDate.get(), invoiceDate.get())) <= windowDays;

			if (c.decision() == Decision.DISAPPROVED) {
				// A disapproved invoice is not a duplicate payment risk, but the clerk should know it was rejected before.
				if ((sameNumber && sameVendor) || (sameNumber && sameTotal) || (sameVendor && sameTotal && sameDate)) {
					checks.add(new Check("PREVIOUSLY_DISAPPROVED", Severity.REVIEW, disapprovedMessage(c),
							sameNumber ? List.of("invoiceNumber") : List.of("total", "invoiceDate")));
				}
				continue;
			}

			MatchType type;
			String code;
			Severity severity;
			List<String> fields;
			if (sameNumber && sameVendor) {
				type = MatchType.EXACT; code = "DUPLICATE_EXACT"; severity = Severity.BLOCK;
				fields = List.of("invoiceNumber");
			}
			else if (sameNumber && sameTotal) { // different vendor
				type = MatchType.LIKELY; code = "DUPLICATE_LIKELY"; severity = Severity.BLOCK;
				fields = List.of("invoiceNumber");
			}
			else if (sameVendor && sameTotal && sameDate) {
				type = MatchType.LIKELY; code = "DUPLICATE_LIKELY"; severity = Severity.BLOCK;
				fields = List.of("total", "invoiceDate");
			}
			else if (sameVendor && sameTotal && withinWindow) {
				type = MatchType.POSSIBLE; code = "POSSIBLE_DUPLICATE"; severity = Severity.REVIEW;
				fields = List.of("total", "invoiceDate");
			}
			else {
				continue;
			}
			checks.add(new Check(code, severity, message(type, c), fields));
			matches.add(new DuplicateMatch(c.id(), c.vendorName(), c.invoiceNumber(), c.invoiceDate(), c.total(),
					c.confirmedAt(), type));
		}
		return new DuplicateResult(checks, matches);
	}

	private String message(MatchType type, ConfirmedInvoice c) {
		return type == MatchType.POSSIBLE
				? "Similar invoice approved on " + when(c) + ": " + what(c) + " (same supplier and amount)."
				: "Already approved on " + when(c) + ": " + what(c) + ".";
	}

	private String disapprovedMessage(ConfirmedInvoice c) {
		String reason = c.disapprovalReason() == null ? "" : " Reason given: " + c.disapprovalReason();
		return "Disapproved before, on " + when(c) + ": " + what(c) + "." + reason;
	}

	private String when(ConfirmedInvoice c) {
		return c.confirmedAt() == null ? "an earlier date" : CONFIRMED_DATE.format(c.confirmedAt().atZone(clock.getZone()));
	}

	private static String what(ConfirmedInvoice c) {
		String amount = Money.parse(c.total()).map(t -> Money.fmt(t, c.currency())).orElse(Objects.toString(c.total(), "?"));
		return c.vendorName() + " invoice " + c.invoiceNumber() + " for " + amount;
	}

	private static String val(Field f) {
		return f == null ? null : f.value();
	}
}
