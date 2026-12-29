import { CircleDashedIcon, EyeIcon, EyeOffIcon } from "lucide-react";

import type { WorkspaceMembership } from "@/api/types.gen";

import type { StatusDefs } from "@/components/patterns/status/status-def";

type MemberPublicActivity = NonNullable<WorkspaceMembership["publicActivity"]>;

/** A member's answer to this workspace's public activity question, as a workspace admin reads it on Members. */
export const MEMBER_PUBLIC_ACTIVITY_DEFS: StatusDefs<MemberPublicActivity> = {
	NOT_ANSWERED: {
		label: "Not answered yet",
		icon: CircleDashedIcon,
		badgeVariant: "outline",
		description: "They have not answered this workspace’s question.",
	},
	SHOWN: {
		label: "Shown",
		icon: EyeIcon,
		badgeVariant: "secondary",
		description: "They chose to show their activity on the public activity page.",
	},
	HIDDEN: {
		label: "Chose to hide",
		icon: EyeOffIcon,
		badgeVariant: "outline",
		description: "They chose to keep their activity off the public activity page.",
	},
};
