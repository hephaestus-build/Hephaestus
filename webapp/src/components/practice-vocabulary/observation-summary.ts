export function observationSummaryText({
	summary,
	withheld,
}: {
	summary: string | null;
	withheld: boolean;
}): string {
	if (withheld) {
		return "This observation is withheld because its sources may not be used here.";
	}
	return summary ?? "This observation has no summary.";
}
