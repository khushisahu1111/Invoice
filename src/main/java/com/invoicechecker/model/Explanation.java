package com.invoicechecker.model;

import java.util.List;

/**
 * A plain-language explanation of a check result, written by the AI for the clerk.
 * It explains; it never decides. The status always comes from the rules.
 */
public record Explanation(String summary, List<Point> points, List<String> checklist) {

	/** One explained problem or note. severity is BLOCK, REVIEW or INFO, copied from the checks. */
	public record Point(String title, String severity, String explanation, String whatToCheck) {
	}
}
