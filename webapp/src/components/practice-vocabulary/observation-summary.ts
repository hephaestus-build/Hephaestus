export function observationSummaryText({
	summary,
	withheld,
}: {
	summary: string | null;
	withheld: boolean;
}): string {
	if (withheld) {
		return "This result is withheld because its sources may not be used here.";
	}
	return summary ?? "This result has no summary.";
}
