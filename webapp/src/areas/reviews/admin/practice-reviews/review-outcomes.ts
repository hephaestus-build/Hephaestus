import type {
	ReviewOverviewFeedbackCounts,
	ReviewOverviewResultCounts,
	ReviewStatusCounts,
} from "@/api/types.gen";
import {
	DELIVERY_FAMILY_DEFS,
	DELIVERY_FAMILY_STATES,
	type DeliveryFamily,
} from "@/areas/reviews/vocabulary/delivery-family-defs";
import {
	DELIVERY_STATE_DEFS,
	type CountedDeliveryState,
	type KnownDeliveryState,
} from "@/areas/reviews/vocabulary/delivery-state-defs";
import { RESULT_MARK_DEFS } from "@/areas/reviews/vocabulary/result-mark-defs";
import { type StatusDef, statusValues } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS, outcomeCountNoun } from "@/components/practice-vocabulary/outcome-defs";
import {
	REVIEW_STATUS_DEFS,
	type ReviewStatus,
} from "@/components/practice-vocabulary/review-status-defs";
import { toUtcDayParam } from "@/lib/date-range-search";
import { shownFigure, type ShownSum, shownSum } from "@/lib/small-counts";

import type { FeedbackSearch, ProblemsSearch, ResultsSearch, ReviewsSearch } from "./review-search";

/** A list tab, filtered: where a count opens. */
export type ReviewListTarget =
	| { list: "reviews"; search: Partial<ReviewsSearch> }
	| { list: "results"; search: Partial<ResultsSearch> }
	| { list: "problems"; search: Partial<ProblemsSearch> }
	| { list: "feedback"; search: Partial<FeedbackSearch> };

/**
 * One count, in the words, icon and colour of the registry that owns its value, and the list
 * filtered to exactly the rows it counts: the server counts by the same predicate the list filters on.
 */
export interface OutcomeSlot {
	key: string;
	def: StatusDef;
	label: string;
	count: number;
	/** How many figures the server withheld from `count`, which is then a lower bound. */
	missing?: number;
	target?: ReviewListTarget;
}

/**
 * The days a count covers, as the lists' `from`/`to` params, and the practice it is about. A count
 * built without one names no list, and reads as words only.
 */
export interface OutcomeScope {
	from?: string;
	to?: string;
	utcDates?: true;
	liveOnly?: true;
	practiceSlug?: string;
}

/**
 * What each split is called as a legend's accessible name, wherever it is drawn — a stage's tile, a
 * practice's level — so a screen reader meets one name for one split.
 */
export const OUTCOME_LEGEND_LABELS = {
	reviews: "Reviews by outcome",
	results: "Results by outcome",
	checkedResults: "Results checked by an admin",
	/** The reviews of the range without an outcome yet, listed apart from the outcomes. */
	openReviews: "Reviews not finished yet",
	feedback: "Feedback by delivery",
} as const;

const lower = (def: StatusDef) => def.label.toLowerCase();

export const REVIEW_COUNT = {
	QUEUED: "queued",
	RUNNING: "running",
	COMPLETE: "complete",
	PARTIAL: "partial",
	FAILED: "failed",
	CANCELLED: "cancelled",
} satisfies Record<string, keyof ReviewStatusCounts>;

/** A slot built with a scope, which always names the list it opens. */
type ScopedOutcomeSlot = OutcomeSlot & { target: ReviewListTarget };

export function reviewSlots(counts: ReviewStatusCounts, scope: OutcomeScope): ScopedOutcomeSlot[];
export function reviewSlots(counts: ReviewStatusCounts, scope?: OutcomeScope): OutcomeSlot[];
export function reviewSlots(counts: ReviewStatusCounts, scope?: OutcomeScope): OutcomeSlot[] {
	return statusValues(REVIEW_STATUS_DEFS).map((status) => ({
		key: status,
		def: REVIEW_STATUS_DEFS[status],
		label: lower(REVIEW_STATUS_DEFS[status]),
		...shownFigure(counts[REVIEW_COUNT[status]]),
		target: scope && {
			list: "reviews",
			search: { ...scopeSearch(scope), status: [status] },
		},
	}));
}

// Cancelled reviews ended without finishing; exclude them from finished-review and failure-share counts.
export const FINISHED_REVIEW_STATUSES = [
	"COMPLETE",
	"PARTIAL",
	"FAILED",
] as const satisfies readonly ReviewStatus[];

/** The statuses a review ends in, which is what a count of reviews in a range splits into. */
export const ENDED_REVIEW_STATUSES = [
	...FINISHED_REVIEW_STATUSES,
	"CANCELLED",
] as const satisfies readonly ReviewStatus[];

/** The reviews that finished, by `FINISHED_REVIEW_STATUSES`. */
export function finishedCount(counts: ReviewStatusCounts): ShownSum {
	return shownSum([counts.complete, counts.partial, counts.failed].map(shownFigure));
}

export function resultSlots(
	counts: ReviewOverviewResultCounts,
	scope?: OutcomeScope,
): OutcomeSlot[] {
	const search = scope && scopeSearch(scope);
	return [
		{
			key: "met",
			def: OUTCOME_DEFS.MET,
			label: outcomeCountNoun("MET", counts.met ?? 0),
			...shownFigure(counts.met),
			target: search && { list: "results", search: { ...search, outcome: ["MET"] } },
		},
		{
			key: "notMet",
			def: OUTCOME_DEFS.NOT_MET,
			label: outcomeCountNoun("NOT_MET", counts.notMet ?? 0),
			...shownFigure(counts.notMet),
			target: search && { list: "results", search: { ...search, outcome: ["NOT_MET"] } },
		},
		...(["DOES_NOT_APPLY", "COULD_NOT_DETERMINE"] as const).map((status) => ({
			key: status,
			def: OUTCOME_DEFS[status],
			label: lower(OUTCOME_DEFS[status]),
			...shownFigure(status === "DOES_NOT_APPLY" ? counts.doesNotApply : counts.couldNotDetermine),
			target: search && {
				list: "results" as const,
				search: { ...search, outcome: [status] },
			},
		})),
	];
}

export function markedIncorrectSlot(count: number | null, scope?: OutcomeScope): OutcomeSlot {
	return {
		key: "markedIncorrect",
		def: RESULT_MARK_DEFS.INCORRECT,
		label: lower(RESULT_MARK_DEFS.INCORRECT),
		...shownFigure(count),
		target: scope && {
			list: "results",
			search: { ...scopeSearch(scope), markedIncorrect: true },
		},
	};
}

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
export function familyCount(
	counts: ReviewOverviewFeedbackCounts,
	family: DeliveryFamily,
): ShownSum {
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
		if (slot.key === "UNCONFIRMED") {
			return { ...slot, def: { ...slot.def, badgeVariant: "default" } };
		}
		if (slot.key !== "WITHHELD") {
			return slot;
		}
		return {
			...slot,
			def: { ...slot.def, badgeVariant: "warning" },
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

export function slotsTotal(slots: readonly OutcomeSlot[]): ShownSum {
	return shownSum(slots.map(({ count, missing = 0 }) => ({ count, missing })));
}

/** The UTC days from `from` through the day of `nowMs`, as the lists' day params. */
export function rangeScope(from: Date, nowMs: number): OutcomeScope {
	return { from: toUtcDayParam(from), to: toUtcDayParam(new Date(nowMs)), utcDates: true };
}

export function scopeSearch(
	scope: OutcomeScope,
): Pick<FeedbackSearch, "from" | "to" | "utcDates" | "liveOnly" | "practiceSlug"> {
	return {
		from: scope.from,
		to: scope.to,
		...(scope.liveOnly ? { liveOnly: true as const } : {}),
		...(scope.utcDates === undefined ? {} : { utcDates: scope.utcDates }),
		practiceSlug: scope.practiceSlug === undefined ? undefined : [scope.practiceSlug],
	};
}

export interface AttentionGroup<TState> {
	state: TState;
	/** Every row the group counts. */
	list: ReviewListTarget;
	/**
	 * What the count is out of over the same window: the reviews that finished, or the feedback that
	 * was sent. Absent while it loads, when the count stands alone.
	 */
	of?: number;
}

/** A range by name, as a sentence leads with it and ends with it: "Last 30 days", "in the last 30 days". */
export interface AttentionRange {
	label: string;
	during: string;
}
