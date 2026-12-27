import {
	CircleCheckBigIcon,
	CircleDotDashedIcon,
	EqualIcon,
	FileMinusIcon,
	FlagIcon,
	GitCompareArrowsIcon,
	HourglassIcon,
	ListXIcon,
	PencilLineIcon,
	ScaleIcon,
	ShieldAlertIcon,
	ShieldCheckIcon,
	SparklesIcon,
	SplitIcon,
	WrenchIcon,
} from "lucide-react";
import {
	definitionFor,
	type StatusDef,
	type StatusDefs,
} from "@/components/patterns/status/status-def";

import type { RemovalGuard, ScanReport } from "@/api/types.gen";

// Compare scan problems against the preceding scan; absence alone establishes no fix.
export type ProblemBaselineState = "NEW" | "UNCHANGED" | "UPDATED" | "ABSENT";
export const PROBLEM_BASELINE_STATES = [
	"NEW",
	"UNCHANGED",
	"UPDATED",
	"ABSENT",
] as const satisfies readonly ProblemBaselineState[];

export type ProblemAbsentReason = "REPAIRED";

export type ScanComparison = Exclude<ScanReport["comparison"], "FIRST_REVIEW">;
export type RemovalGuardState = RemovalGuard["state"];

export const SCAN_BASELINE_DEFS: StatusDefs<ProblemBaselineState> = {
	NEW: {
		label: "New",
		icon: SparklesIcon,
		badgeVariant: "warning",
		description: "The earlier review did not record this problem.",
	},
	UNCHANGED: {
		label: "Unchanged",
		icon: EqualIcon,
		badgeVariant: "secondary",
		description: "The earlier review recorded the same problem.",
	},
	UPDATED: {
		label: "Updated",
		icon: PencilLineIcon,
		badgeVariant: "secondary",
		description: "The earlier review recorded this problem with different details.",
	},
	ABSENT: {
		label: "Absent",
		icon: CircleDotDashedIcon,
		badgeVariant: "outline",
		description:
			"The earlier review recorded this problem and this review did not. That alone does not prove a fix.",
	},
};

/**
 * An absent problem whose file was reviewed again, at a new version, under the same standard and
 * method, and met it or recorded a complete set of problems without this one. Only this proves a fix.
 */
export const NOW_MET_DEF: StatusDef = {
	label: "Now met",
	icon: CircleCheckBigIcon,
	badgeVariant: "success",
	description:
		"The file changed and was reviewed again under the same standard. This problem is no longer there.",
};

export function baselineDef(
	state: ProblemBaselineState,
	absentReason: ProblemAbsentReason | null,
): StatusDef {
	return state === "ABSENT" && absentReason === "REPAIRED"
		? NOW_MET_DEF
		: definitionFor(SCAN_BASELINE_DEFS, state);
}

export const METHOD_CHANGED_SENTENCE =
	"The review method changed. This review cannot show which problems were fixed.";

export const SCAN_COMPARISON_DEFS: StatusDefs<ScanComparison> = {
	COMPARABLE: {
		label: "Compared",
		icon: GitCompareArrowsIcon,
		badgeVariant: "secondary",
		description:
			"Compared with the earlier review of this repository under the same standard and method.",
	},
	FIRST_SCAN: {
		label: "First review",
		icon: FlagIcon,
		badgeVariant: "outline",
		description:
			"No earlier review of this repository to compare with. Every problem is new to this baseline.",
	},
	METHOD_CHANGED: {
		label: "Method changed",
		icon: WrenchIcon,
		badgeVariant: "warning",
		description: METHOD_CHANGED_SENTENCE,
	},
	STANDARD_CHANGED: {
		label: "Standard changed",
		icon: ScaleIcon,
		badgeVariant: "warning",
		description:
			"A practice changed what it asks for since the earlier review. This review cannot show which problems were fixed.",
	},
	INCOMPLETE: {
		label: "Not comparable",
		icon: HourglassIcon,
		badgeVariant: "warning",
		description:
			"This review or the earlier one did not cover every file. Problems it did not reach stay as they were, not fixed.",
	},
	MIXED: {
		label: "Partly compared",
		icon: SplitIcon,
		badgeVariant: "warning",
		description:
			"Some practices can be compared with the earlier review and some cannot. Each practice says which.",
	},
	NOT_COMPARABLE: {
		label: "No comparison",
		icon: ListXIcon,
		badgeVariant: "warning",
		description: "This review cannot be compared with the earlier one, so no problem is compared.",
	},
};

/**
 * Whether files missing from this review's listing were recorded as removed from the repository.
 * A removed file is report history, not a fixed problem.
 */
export const REMOVAL_GUARD_DEFS: StatusDefs<RemovalGuardState> = {
	APPLIED: {
		label: "Removed files recorded",
		icon: FileMinusIcon,
		badgeVariant: "secondary",
		description:
			"The file listing was complete, so files no longer in the repository were recorded as removed.",
	},
	NOT_NEEDED: {
		label: "No files removed",
		icon: ShieldCheckIcon,
		badgeVariant: "outline",
		description: "Every file of the earlier review is still in the repository.",
	},
	INCOMPLETE_LISTING: {
		label: "Listing incomplete",
		icon: ListXIcon,
		badgeVariant: "warning",
		description:
			"The review could not list every file, so no file was recorded as removed. Missing files are not counted as fixed.",
	},
	SUSPECT_LISTING: {
		label: "Listing not trusted",
		icon: ShieldAlertIcon,
		badgeVariant: "warning",
		description:
			"Too many files disappeared at once to trust the listing, so no file was recorded as removed.",
	},
};
