import { CircleAlertIcon, OctagonAlertIcon, TriangleAlertIcon } from "lucide-react";

import type { FindingSeverity } from "@/api/types.gen";

import type { StatusDefs } from "@/components/patterns/status/status-def";

/** How much a Finding matters that names a problem. */
export const SEVERITY_DEFS: StatusDefs<FindingSeverity> = {
	CRITICAL: {
		label: "Critical",
		icon: OctagonAlertIcon,
		badgeVariant: "destructive",
		description: "Serious enough to hold up the work until it is addressed.",
	},
	MAJOR: {
		label: "Major",
		icon: TriangleAlertIcon,
		badgeVariant: "destructive",
		description: "Worth fixing before this work is considered done.",
	},
	MINOR: {
		label: "Minor",
		icon: CircleAlertIcon,
		badgeVariant: "warning",
		description: "Worth knowing about, but it does not block anything.",
	},
};
