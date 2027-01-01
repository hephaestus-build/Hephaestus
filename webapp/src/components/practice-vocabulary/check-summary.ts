export function checkSummaryText({
	summary,
	withheld,
}: {
	summary: string | null;
	withheld: boolean;
}): string {
	if (withheld) {
		return "This check is withheld because its sources may not be used here.";
	}
	return summary ?? "This check has no summary.";
}
