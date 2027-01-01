/** A missing summary represents denied source authority, while the check’s facts remain. */
export function resultSummary(check: { summary?: string | null }): string {
	return check.summary ?? "Check text unavailable";
}

export const CHECK_WORDS_UNAVAILABLE =
	"The check text and evidence are unavailable because source access could not be verified.";
