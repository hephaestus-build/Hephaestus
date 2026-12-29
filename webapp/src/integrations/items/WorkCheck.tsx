import {
	BanIcon,
	CircleCheckIcon,
	CircleDashedIcon,
	CircleMinusIcon,
	CircleXIcon,
	ClockIcon,
	SkipForwardIcon,
} from "lucide-react";
import type { CheckState, WorkItem } from "@/api/types.gen";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";

const checks = {
	SUCCESS: {
		label: "Checks passed",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The checks passed.",
	},
	FAILURE: {
		label: "Checks failed",
		icon: CircleXIcon,
		badgeVariant: "destructive",
		description: "At least one check failed.",
	},
	PENDING: {
		label: "Checks pending",
		icon: ClockIcon,
		badgeVariant: "warning",
		description: "The checks have no final result yet.",
	},
	CANCELLED: {
		label: "Checks canceled",
		icon: BanIcon,
		badgeVariant: "secondary",
		description: "The checks stopped before they finished.",
	},
	NONE: {
		label: "No checks",
		icon: CircleMinusIcon,
		badgeVariant: "outline",
		description: "The provider reports no checks.",
	},
	NO_PIPELINE: {
		label: "No pipeline",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description: "The provider reports no pipeline.",
	},
	SKIPPED: {
		label: "Checks skipped",
		icon: SkipForwardIcon,
		badgeVariant: "secondary",
		description: "The provider skipped the checks.",
	},
} satisfies StatusDefs<CheckState>;

/** A missing observation says nothing about whether checks ran. */
export function WorkCheck({ work }: { work: Pick<WorkItem, "checks"> }) {
	return work.checks && <StatusBadge def={definitionFor(checks, work.checks)} wrap />;
}
