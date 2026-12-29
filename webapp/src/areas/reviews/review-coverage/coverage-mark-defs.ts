import {
	CircleDashedIcon,
	CircleSlashIcon,
	ClockIcon,
	EyeOffIcon,
	FileCheck2Icon,
} from "lucide-react";

import type { CoverageMark } from "@/areas/reviews/review-coverage/coverage-tree";
import { type StatusDefs, UNKNOWN_STATUS_DEF } from "@/components/patterns/status/status-def";

/**
 * What became of the pairs under one row of a review's coverage tree. The words match the pair
 * statuses in `SCAN_ENTRY_DEFS`, so a file and its practices read alike.
 */
export const COVERAGE_MARK_DEFS = {
	PLANNED: {
		label: "Waiting",
		icon: ClockIcon,
		badgeVariant: "outline",
		description: "Listed for review. The review has not reached every practice here yet.",
	},
	REVIEWED: {
		label: "Reviewed",
		icon: FileCheck2Icon,
		badgeVariant: "secondary",
		description: "Every practice here was reviewed, or its earlier observation reused.",
	},
	PARTLY_REVIEWED: {
		label: "Partly reviewed",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description: "Some practices here were reviewed and some were not. This is not an observation.",
	},
	NOT_REVIEWED: {
		label: "Not reviewed",
		icon: CircleSlashIcon,
		badgeVariant: "outline",
		description:
			"The review ended before any practice here was reviewed. This is not an observation.",
	},
	WITHHELD: {
		label: "Withheld",
		icon: EyeOffIcon,
		badgeVariant: "warning",
		description: "Every observation here was withheld for a recorded reason.",
	},
	UNKNOWN: UNKNOWN_STATUS_DEF,
} satisfies StatusDefs<CoverageMark>;
