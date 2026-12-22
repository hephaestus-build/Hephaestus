const BUDGET_PATTERN = /^(?:0|[1-9]\d*)(?:\.\d{1,4})?$/u;

/** Why the server would refuse this budget of a repository review, or null for one it takes. */
export function reviewBudgetError(text: string): string | null {
	if (!BUDGET_PATTERN.test(text.trim())) {
		return "Enter an amount in US dollars with at most four decimal places, such as 25 or 12.50.";
	}
	const value = Number(text);
	return value < 0.0001 || value > 100_000 ? "Enter an amount from $0.0001 to $100,000." : null;
}
