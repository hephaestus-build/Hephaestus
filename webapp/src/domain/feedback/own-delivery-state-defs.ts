import { CircleAlertIcon, CircleCheckIcon, CircleHelpIcon } from "lucide-react";

import type { ReviewFeedback } from "@/api/types.gen";
import {
	definitionFor,
	isKnownValue,
	type StatusDefs,
} from "@/components/patterns/status/status-def";

// The developer's own feedback leaves out a missing delivery time; the admin's review feedback sends null.
// The display also handles a destination that this client cannot name.
export type DeliveryFacts = Pick<ReviewFeedback, "state"> & {
	destination: string;
	deliveredAt?: Date | null;
};

// Developers see failed or unconfirmed feedback only when a copy appeared on the work.
const PARTLY_DELIVERED = "Partly delivered";
const PARTIAL_DELIVERY_DEFS = {
	UNCONFIRMED: {
		label: PARTLY_DELIVERED,
		icon: CircleHelpIcon,
		badgeVariant: "outline",
		description: "Part of this feedback appeared on the work. The rest is not confirmed.",
	},
	FAILED: {
		label: PARTLY_DELIVERED,
		icon: CircleAlertIcon,
		badgeVariant: "destructive",
		description: "Part of this feedback appeared on the work. Another part failed to post.",
	},
} satisfies StatusDefs<string>;

export const OWN_DELIVERY_STATE_DEFS = {
	DELIVERED: {
		label: "Delivered",
		icon: CircleCheckIcon,
		badgeVariant: "success",
		description: "It reached the developer at its destination.",
	},
	...PARTIAL_DELIVERY_DEFS,
} satisfies StatusDefs<string>;

/** Part of the feedback is on the work, while another copy failed or is not confirmed. */
export function isPartialDelivery(feedback: DeliveryFacts): boolean {
	return (
		feedback.destination === "ON_WORK" &&
		isKnownValue(PARTIAL_DELIVERY_DEFS, feedback.state) &&
		feedback.deliveredAt != null
	);
}

/** The delivered and the partly delivered feedback: the only feedback the developer pages name. */
export function exposedFeedback<TFeedback extends DeliveryFacts>(
	feedback: TFeedback[],
): TFeedback[] {
	return feedback.filter((piece) => piece.state === "DELIVERED" || isPartialDelivery(piece));
}

export function partialDeliveryDescription(feedback: DeliveryFacts): string {
	return definitionFor(PARTIAL_DELIVERY_DEFS, feedback.state).description;
}
