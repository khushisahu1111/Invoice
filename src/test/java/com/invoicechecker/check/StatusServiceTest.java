package com.invoicechecker.check;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.invoicechecker.model.Check;
import com.invoicechecker.model.Severity;
import com.invoicechecker.model.Status;

class StatusServiceTest {

	private final StatusService service = new StatusService();

	@Test
	void blockWins() {
		assertThat(service.status(List.of(c("A", Severity.INFO), c("B", Severity.REVIEW), c("C", Severity.BLOCK))))
				.isEqualTo(Status.BLOCKED);
	}

	@Test
	void reviewOnlyGivesReview() {
		assertThat(service.status(List.of(c("A", Severity.REVIEW), c("B", Severity.INFO)))).isEqualTo(Status.REVIEW);
	}

	@Test
	void infoOnlyGivesReady() {
		assertThat(service.status(List.of(c("A", Severity.INFO)))).isEqualTo(Status.READY);
	}

	@Test
	void noChecksGivesReady() {
		assertThat(service.status(List.of())).isEqualTo(Status.READY);
	}

	@Test
	void sortsBlockThenReviewThenInfoAndKeepsRuleOrderWithinSeverity() {
		List<Check> sorted = service.sort(List.of(
				c("INFO_1", Severity.INFO),
				c("REVIEW_1", Severity.REVIEW),
				c("BLOCK_1", Severity.BLOCK),
				c("REVIEW_2", Severity.REVIEW),
				c("INFO_2", Severity.INFO),
				c("BLOCK_2", Severity.BLOCK)));

		assertThat(sorted).extracting(Check::code)
				.containsExactly("BLOCK_1", "BLOCK_2", "REVIEW_1", "REVIEW_2", "INFO_1", "INFO_2");
	}

	private static Check c(String code, Severity severity) {
		return new Check(code, severity, code, List.of());
	}
}
