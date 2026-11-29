package com.invoicechecker.check;

import java.util.Comparator;
import java.util.List;

import org.springframework.stereotype.Service;

import com.invoicechecker.model.Check;
import com.invoicechecker.model.Severity;
import com.invoicechecker.model.Status;

/** Turns checks into a status: any BLOCK → BLOCKED, else any REVIEW → REVIEW, else READY. */
@Service
public class StatusService {

	public Status status(List<Check> checks) {
		if (checks.stream().anyMatch(c -> c.severity() == Severity.BLOCK)) {
			return Status.BLOCKED;
		}
		if (checks.stream().anyMatch(c -> c.severity() == Severity.REVIEW)) {
			return Status.REVIEW;
		}
		return Status.READY;
	}

	/** BLOCK → REVIEW → INFO. The sort is stable, so the rule order is kept within each severity. */
	public List<Check> sort(List<Check> checks) {
		return checks.stream().sorted(Comparator.comparing(Check::severity)).toList();
	}
}
