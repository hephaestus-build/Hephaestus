import { MessageSquareTextIcon } from "lucide-react";

import type { ReviewOverview, ReviewOverviewFeedbackCounts } from "@/api/types.gen";
import {
	DELIVERY_FAMILY_DEFS,
	DELIVERY_FAMILY_STATES,
	type DeliveryFamily,
} from "@/areas/reviews/vocabulary/delivery-family-defs";
import { type StatusDef, statusValues } from "@/components/patterns/status/status-def";
import {
	type CountedDeliveryState,
	DELIVERY_STATE_DEFS,
	type KnownDeliveryState,
} from "@/domain/feedback/delivery-state-defs";
import { exactCount, shownFigure, type ShownSum, shownSum } from "@/lib/small-counts";

import type { StageDef } from "./pipeline-stages";
import {
	type AttentionGroup,
	type OutcomeScope,
	type OutcomeSlot,
	type ReviewListTarget,
	scopeSearch,
	slotsTotal,
} from "./review-outcomes";
import type { ReviewCountState, ReviewOverviewState } from "./review-states";

const lower = (def: StatusDef) => def.label.toLowerCase();

const FEEDBACK_COUNT: Record<CountedDeliveryState, keyof ReviewOverviewFeedbackCounts> = {
	READY: "ready",
	DELIVERED: "delivered",
	UNCONFIRMED: "unconfirmed",
	WITHHELD: "withheld",
	REJECTED: "rejected",
	REPLACED: "replaced",
	FAILED: "failed",
};

/** How many pieces of feedback are in one delivery family. */
function familyCount(counts: ReviewOverviewFeedbackCounts, family: DeliveryFamily): ShownSum {
	return shownSum(
		DELIVERY_FAMILY_STATES[family].map((state: CountedDeliveryState) =>
			shownFigure(counts[FEEDBACK_COUNT[state]]),
		),
	);
}

/**
 * Feedback by delivery family, each opening the Feedback list filtered to exactly the states it
 * counts — and, for a practice's or a developer's counts, to the feedback citing that practice or
 * addressed to that developer.
 */
export function feedbackSlots(
	counts: ReviewOverviewFeedbackCounts,
	scope?: OutcomeScope,
): OutcomeSlot[] {
	return statusValues(DELIVERY_FAMILY_DEFS).map((family) => ({
		key: family,
		def: DELIVERY_FAMILY_DEFS[family],
		label: lower(DELIVERY_FAMILY_DEFS[family]),
		...familyCount(counts, family),
		target: scope && {
			list: "feedback",
			search: {
				...scopeSearch(scope),
				state: [...DELIVERY_FAMILY_STATES[family]],
			},
		},
	}));
}

export function overviewFeedbackSlots(
	counts: ReviewOverviewFeedbackCounts,
	scope?: OutcomeScope,
): OutcomeSlot[] {
	const search = (state: KnownDeliveryState[]): ReviewListTarget | undefined =>
		scope && {
			list: "feedback",
			search: { ...scopeSearch(scope), state },
		};
	const slots = feedbackSlots(counts, scope).map((slot): OutcomeSlot => {
		if (slot.key !== "WITHHELD") {
			return slot;
		}
		return {
			...slot,
			def: { ...slot.def, badgeVariant: "outline" },
			...shownSum([shownFigure(counts.withheld), shownFigure(counts.rejected)]),
			target: search(["WITHHELD", "REJECTED"]),
		};
	});
	return [
		...slots,
		{
			key: "REPLACED",
			def: DELIVERY_STATE_DEFS.REPLACED,
			label: lower(DELIVERY_STATE_DEFS.REPLACED),
			...shownFigure(counts.replaced),
			target: search(["REPLACED"]),
		},
	];
}

/** The feedback of the reviews, as a tile beside the other stages draws it. */
export const FEEDBACK_STAGE: StageDef = {
	key: "feedback",
	title: "Feedback",
	legend: "Feedback by delivery",
	icon: MessageSquareTextIcon,
	noun: (count) => (count === 1 ? "piece of feedback" : "pieces of feedback"),
	perBucket: (bucket) => bucket.feedback,
	total: ({ feedback }) => feedback && slotsTotal(overviewFeedbackSlots(feedback)),
	slots: ({ feedback }, scope) => (feedback ? overviewFeedbackSlots(feedback, scope) : []),
};

/** A count the overview already holds, in the state of the overview itself. */
function overviewCount(
	overview: ReviewOverviewState,
	count: (overview: ReviewOverview) => ShownSum | null,
): ReviewCountState {
	return overview.status === "ready"
		? { status: "ready", total: count(overview.overview), stale: overview.stale }
		: overview;
}

/** The feedback that failed to deliver, out of the feedback that was sent. */
export function deliveryFailures(
	scope: OutcomeScope,
	overview: ReviewOverviewState,
): AttentionGroup<ReviewCountState> {
	const feedback = overview.status === "ready" ? overview.overview.feedback : null;
	return {
		state: overviewCount(
			overview,
			(counted) => counted.feedback && shownFigure(counted.feedback.failed),
		),
		list: { list: "feedback", search: { ...scopeSearch(scope), state: ["FAILED"] } },
		of:
			feedback === null
				? undefined
				: exactCount(
						shownSum([feedback.delivered, feedback.unconfirmed, feedback.failed].map(shownFigure)),
					),
	};
}
