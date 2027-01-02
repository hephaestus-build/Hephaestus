import { CircleCheckIcon, EyeOffIcon } from "lucide-react";

import type { ReviewFeedback } from "@/api/types.gen";
import type { StatusDefs } from "@/components/patterns/status/status-def";

/** What became of one comment on the work. Only feedback that reached the work is listed. */
export const FEEDBACK_DELIVERY_DEFS = {
	DELIVERED: {
		label: "Delivered",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "The comment reached the work.",
	},
	WITHDRAWN: {
		label: "Withdrawn",
		icon: EyeOffIcon,
		badgeVariant: "warning",
		description: "The comment reached the work. Hephaestus took it back later.",
	},
} satisfies StatusDefs<string>;

export function feedbackDelivery({ withdrawn }: Pick<ReviewFeedback, "withdrawn">) {
	return withdrawn ? FEEDBACK_DELIVERY_DEFS.WITHDRAWN : FEEDBACK_DELIVERY_DEFS.DELIVERED;
}
