import { CircleDashed, CircleStop, CircleCheck } from "lucide-react";

import type { PracticeState } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

/**
 * Whether a practice is in use (ADR 0118). Practice setup lists practices in use only, so it shows
 * the badge for a stopped practice alone: on every other row it would say the same thing.
 */
export const PRACTICE_STATE_DEFS: StatusDefs<PracticeState> = {
	ACTIVE: {
		label: "In use",
		icon: CircleCheck,
		badgeVariant: "outline",
		description: "Its review and feedback settings apply.",
	},
	STOPPED: {
		label: "Stopped",
		icon: CircleStop,
		badgeVariant: "warning",
		description:
			"Hephaestus starts no new review of this practice and sends no feedback from it. Its version, results, feedback mode and group stay. After you resume it, new work is reviewed again.",
	},
	DRAFT: {
		label: "Draft",
		icon: CircleDashed,
		badgeVariant: "secondary",
		description: "Only workspace admins see it, and it is reviewed only when an admin tries it.",
	},
};
