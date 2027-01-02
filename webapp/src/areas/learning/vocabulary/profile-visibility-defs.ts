import { Eye, EyeOff } from "lucide-react";

import type { StatusDefs } from "@/components/patterns/status/status-def";

export type ProfileVisibility = "VISIBLE" | "HIDDEN";

/**
 * Whether a group's practices appear on the practice profiles developers read.
 */
export const PROFILE_VISIBILITY_DEFS: StatusDefs<ProfileVisibility> = {
	VISIBLE: {
		label: "On Practices pages",
		icon: Eye,
		badgeVariant: "outline",
		description: "This group’s practices appear on the Practices pages that developers read.",
	},
	HIDDEN: {
		label: "Off Practices pages",
		icon: EyeOff,
		badgeVariant: "secondary",
		description:
			"Reviews still run and still record what they find. Only the display on Practices pages is off.",
	},
};
