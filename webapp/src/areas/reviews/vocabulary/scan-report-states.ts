// File status describes one practice-file pair in the scan report.
export type ScanEntryStatus = "JUDGED" | "REUSED" | "WITHHELD" | "LISTED" | "NOT_REVIEWED";
export const SCAN_ENTRY_STATUSES = [
	"JUDGED",
	"REUSED",
	"WITHHELD",
	"LISTED",
	"NOT_REVIEWED",
] as const satisfies readonly ScanEntryStatus[];

// Compare scan problems against the preceding scan; absence alone establishes no fix.
export type ProblemBaselineState = "NEW" | "UNCHANGED" | "UPDATED" | "ABSENT";
export const PROBLEM_BASELINE_STATES = [
	"NEW",
	"UNCHANGED",
	"UPDATED",
	"ABSENT",
] as const satisfies readonly ProblemBaselineState[];
