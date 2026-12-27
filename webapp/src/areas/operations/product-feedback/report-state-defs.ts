import {
	CircleAlert,
	CircleCheck,
	Clock,
	Globe,
	Inbox,
	Lock,
	LockOpen,
	PenLine,
	Send,
} from "lucide-react";

import type { MyProductFeedback } from "@/api/types.gen";
import type { StatusDefs } from "@/components/common/status-def";

/** Where one of the person's reports is, as Your product feedback badges it. */
export const REPORT_STATE_DEFS: StatusDefs<MyProductFeedback["state"]> = {
	SAVED_FOR_ADMINS: {
		label: "Saved for admins",
		icon: Inbox,
		badgeVariant: "secondary",
		description: "It is saved on this instance for its admins. It is not on GitHub.",
	},
	DRAFTING: {
		label: "Drafting",
		icon: PenLine,
		badgeVariant: "outline",
		description: "Hephaestus prepares the issue from your report.",
	},
	HELD: {
		label: "Public soon",
		icon: Clock,
		badgeVariant: "outline",
		description:
			"Its issue is drafted. It waits a few minutes before it becomes public, so you can still keep it private or edit it.",
	},
	FILING: {
		label: "Updating GitHub",
		icon: Send,
		badgeVariant: "outline",
		description: "Hephaestus is waiting for GitHub to confirm the change.",
	},
	FILED: {
		label: "On GitHub",
		icon: CircleCheck,
		badgeVariant: "success",
		description: "It is an issue on GitHub.",
	},
	STOPPED: {
		label: "Needs attention",
		icon: CircleAlert,
		badgeVariant: "warning",
		description: "GitHub did not confirm the change. The report stays saved on this instance.",
	},
};

/** Who can read the report now. */
export type ReportVisibility = "PUBLIC" | "CAN_BECOME_PUBLIC" | "PRIVATE" | "UNKNOWN";

export const REPORT_VISIBILITY_DEFS: StatusDefs<ReportVisibility> = {
	PUBLIC: {
		label: "Public",
		icon: Globe,
		badgeVariant: "outline",
		description: "It is a public issue on GitHub. Anyone can read it.",
	},
	CAN_BECOME_PUBLIC: {
		label: "Private for now",
		icon: LockOpen,
		badgeVariant: "outline",
		description: "It can become a public issue on GitHub. A check can still keep it private.",
	},
	UNKNOWN: {
		label: "Visibility unknown",
		icon: CircleAlert,
		badgeVariant: "warning",
		description: "The issue may be public. GitHub has not confirmed who can read it.",
	},
	PRIVATE: {
		label: "Private",
		icon: Lock,
		badgeVariant: "secondary",
		description: "It is not public.",
	},
};

/** A public route can still be a plan or a write that GitHub has not confirmed. */
export function reportVisibility(
	report: Pick<MyProductFeedback, "state" | "route">,
): ReportVisibility {
	if (report.route !== "PUBLIC") {
		return "PRIVATE";
	}
	if (report.state === "FILING" || report.state === "STOPPED") {
		return "UNKNOWN";
	}
	return report.state === "FILED" ? "PUBLIC" : "CAN_BECOME_PUBLIC";
}
