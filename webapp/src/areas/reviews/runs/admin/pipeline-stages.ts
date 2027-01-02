import { type LucideIcon, ScanSearchIcon } from "lucide-react";

import type { ReviewBucket, ReviewOverview, ReviewStatusCounts } from "@/api/types.gen";
import { ReviewIcon } from "@/components/icons/concept-icons";
import { REVIEW_STATUS_DEFS } from "@/domain/reviews/review-status-defs";
import { shownFigure, type ShownSum, shownSum } from "@/lib/small-counts";

import type { OutcomeMixProps } from "./OutcomeMix";
import { type OutcomeScope, type OutcomeSlot, scopeSearch } from "./review-list-target";
import {
	ENDED_REVIEW_STATUSES,
	markedIncorrectSlot,
	OUTCOME_LEGEND_LABELS,
	resultSlots,
	reviewSlots,
	slotsTotal,
} from "./review-outcomes";

/** One tile of the overview: what it counts, from which figures, and the list that it opens. */
export interface StageDef {
	/** The list that the title opens. */
	key: "reviews" | "checks" | "feedback";
	title: string;
	/** The accessible name of what the total splits into. */
	legend: string;
	icon: LucideIcon;
	noun: (count: number) => string;
	perBucket: (bucket: ReviewBucket) => number | null;
	/** `null` where the server withholds the stage's whole split. */
	total: (overview: ReviewOverview) => ShownSum | null;
	slots: (overview: ReviewOverview, scope?: OutcomeScope) => OutcomeSlot[];
	flags?: (overview: ReviewOverview, scope: OutcomeScope) => OutcomeMixProps["flags"];
	/** What the stage's figures leave out. */
	note?: string;
}

const isFinished = (slot: OutcomeSlot) =>
	(ENDED_REVIEW_STATUSES as readonly string[]).includes(slot.key);

/** What the reviews did: the reviews, then their checks. */
export const REVIEW_STAGES: readonly StageDef[] = [
	{
		key: "reviews",
		title: "Reviews",
		legend: OUTCOME_LEGEND_LABELS.reviews,
		icon: ReviewIcon,
		noun: (count) => (count === 1 ? "review" : "reviews"),
		perBucket: (bucket) => bucket.reviews,
		// Every review requested in the range, whether it has finished or not.
		total: ({ reviews }) => slotsTotal(reviewSlots(reviews)),
		slots: ({ reviews }, scope) => reviewSlots(reviews, scope).filter(isFinished),
		// Reviews not finished yet have no outcome to count: they come last in the row, quiet, and
		// the page re-reads while any are there. How many run and wait right now is the queue's.
		flags: ({ reviews }, scope) => ({
			label: OUTCOME_LEGEND_LABELS.openReviews,
			slots: [openReviewsSlot(reviews, scope)],
		}),
	},
	{
		key: "checks",
		title: "Checks",
		legend: OUTCOME_LEGEND_LABELS.checks,
		icon: ScanSearchIcon,
		noun: (count) => (count === 1 ? "check" : "checks"),
		perBucket: (bucket) => bucket.checks,
		note: "Checks from personal reviews stay private and are not counted.",
		total: ({ checks }) => checks && slotsTotal(resultSlots(checks)),
		slots: ({ checks }, scope) =>
			checks
				? resultSlots(checks, scope).map((slot) => ({
						...slot,
						label: slot.def.label.toLowerCase(),
					}))
				: [],
		flags: ({ checks, resultsMarkedIncorrect }, scope) =>
			checks
				? {
						label: OUTCOME_LEGEND_LABELS.checkedResults,
						slots: [markedIncorrectSlot(resultsMarkedIncorrect, scope)],
					}
				: undefined,
	},
];

/** Reviews of the range not finished yet, queued or running, opening the Reviews table at them. */
function openReviewsSlot(reviews: ReviewStatusCounts, scope: OutcomeScope): OutcomeSlot {
	return {
		key: "open",
		def: REVIEW_STATUS_DEFS.RUNNING,
		label: "not finished yet",
		...shownSum([reviews.queued, reviews.running].map(shownFigure)),
		target: {
			list: "reviews",
			search: { ...scopeSearch(scope), status: ["QUEUED", "RUNNING"] },
		},
	};
}
