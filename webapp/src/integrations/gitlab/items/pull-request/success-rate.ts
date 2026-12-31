/** The share of the tests that ran and passed. A skipped test did not run. */
export function successRate({
	passed,
	total,
	skipped,
}: {
	passed: number;
	total: number;
	skipped: number;
}) {
	const completed = total - skipped;
	return completed > 0 ? Number(((100 * passed) / completed).toFixed(2)) : 0;
}

export function indicator(rate: number) {
	if (rate < 33) {
		return "danger";
	}
	if (rate < 66) {
		return "warning";
	}
	return rate < 90 ? "info" : "success";
}
