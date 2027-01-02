import { addDays } from "date-fns";
import type {
	ReviewTiming,
	ReasonCount,
	ReviewBucket,
	ReviewFeedbackCounts,
	ReviewOverview,
	ReviewPracticeCounts,
	ReviewCheckCounts,
	ReviewStatusCounts,
} from "@/api/types.gen";
import { REVIEW_RANGE_DEFS, reviewRangeStart } from "@/areas/reviews/runs/admin/review-range";
import { withholdingReasonSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import { toDayParam } from "@/lib/date-range-search";
import {
	practiceNameOf,
	ZERO_FEEDBACK,
	groupRefOf,
	locationLabels,
} from "@/mocks/fixtures/review-records";
import { STORY_NOW } from "@/stories/story-clock";
import type { DeliveredCounts } from "./delivery-breakdown";
import type { OutcomeScope } from "./review-outcomes";
import type { OverviewRegionState } from "./review-states";

const outcomeCounts = (
	met: number,
	notMet: number,
	doesNotApply: number,
	couldNotDetermine: number,
): ReviewCheckCounts => ({ met, notMet, doesNotApply, couldNotDetermine });

/** A practice's counts with every figure shown, so a story or a test can add them up. */
type ShownPracticeCounts = Omit<
	ReviewPracticeCounts,
	"checks" | "feedback" | "resultsMarkedIncorrect"
> & {
	checks: ReviewCheckCounts;
	feedback: ReviewFeedbackCounts;
	resultsMarkedIncorrect: number;
};

/** An overview with every figure shown. */
type ShownReviewOverview = Omit<
	ReviewOverview,
	"reviews" | "checks" | "feedback" | "resultsMarkedIncorrect" | "practices"
> & {
	reviews: Record<keyof ReviewStatusCounts, number>;
	checks: ReviewCheckCounts;
	feedback: ReviewFeedbackCounts;
	resultsMarkedIncorrect: number;
	practices: ShownPracticeCounts[];
};

const countsOf = (
	practiceSlug: string,
	checks: ReviewCheckCounts,
	feedback: Partial<ReviewFeedbackCounts>,
	resultsMarkedIncorrect = 0,
): ShownPracticeCounts => ({
	practiceSlug,
	practiceName: practiceNameOf(practiceSlug),
	group: groupRefOf(practiceSlug),
	checks,
	feedback: { ...ZERO_FEEDBACK, ...feedback },
	resultsMarkedIncorrect,
});

export const practiceCounts: ShownPracticeCounts[] = [
	countsOf(
		"thin-controllers",
		outcomeCounts(18, 9, 4, 2),
		{ delivered: 7, withheld: 2, failed: 1 },
		1,
	),
	countsOf(
		"errors-carry-context",
		outcomeCounts(6, 11, 1, 3),
		{ delivered: 6, ready: 1, rejected: 1, replaced: 1 },
		2,
	),
	countsOf("tests-name-the-behaviour", outcomeCounts(9, 2, 3, 0), { delivered: 2 }),
	countsOf("the-change-explains-itself", outcomeCounts(2, 4, 1, 1), {
		delivered: 1,
		withheld: 1,
	}),
	countsOf("product-language", outcomeCounts(0, 1, 1, 0), {}),
];

const OVERVIEW_DAYS = REVIEW_RANGE_DEFS["30d"].days;
const OVERVIEW_FROM = reviewRangeStart(STORY_NOW, "30d");

/**
 * Day by day, oldest first, with quiet weekends and a busy stretch so the bars look like a team's.
 * Each row adds up to its stage's total below, as the server's buckets do.
 */
const PER_DAY = {
	reviews: [
		0, 2, 0, 3, 2, 0, 0, 3, 0, 2, 1, 3, 0, 0, 2, 3, 0, 1, 4, 0, 2, 0, 0, 1, 3, 1, 0, 3, 0, 2,
	],
	checks: [
		0, 5, 3, 0, 0, 6, 1, 4, 3, 7, 0, 0, 4, 5, 0, 2, 8, 1, 4, 0, 0, 2, 6, 2, 1, 5, 0, 4, 1, 4,
	],
	feedback: [
		0, 1, 0, 2, 1, 0, 0, 2, 1, 1, 1, 2, 0, 0, 1, 2, 0, 1, 2, 1, 1, 0, 0, 1, 1, 1, 0, 1, 0, 1,
	],
} as const;

function overviewBuckets(perDay: Record<keyof typeof PER_DAY, readonly number[]>) {
	return Array.from({ length: OVERVIEW_DAYS }, (_, day): ReviewBucket => ({
		start: addDays(OVERVIEW_FROM, day),
		reviews: perDay.reviews[day] ?? 0,
		checks: perDay.checks[day] ?? 0,
		feedback: perDay.feedback[day] ?? 0,
	}));
}

const NOTHING_PER_DAY = Array.from({ length: OVERVIEW_DAYS }, () => 0);

export const practiceReviewOverview: ShownReviewOverview = {
	from: OVERVIEW_FROM,
	to: new Date(STORY_NOW),
	bucket: "DAY",
	buckets: overviewBuckets(PER_DAY),
	reviews: { complete: 31, partial: 1, failed: 3, cancelled: 1, running: 1, queued: 2 },
	checks: outcomeCounts(35, 27, 10, 6),
	resultsMarkedIncorrect: 3,
	// One piece of feedback citing two practices counts for each, so these are not the practices' sum.
	feedback: {
		...ZERO_FEEDBACK,
		delivered: 14,
		withheld: 3,
		failed: 1,
		ready: 1,
		rejected: 1,
		replaced: 1,
		unconfirmed: 1,
	},
	practices: practiceCounts,
};

export const deliveredByLocationCounts: ReasonCount[] = [
	{ reason: "GITHUB", description: locationLabels.GITHUB, count: 8 },
	{ reason: "CONVERSATION", description: locationLabels.CONVERSATION, count: 2 },
	{ reason: "PRACTICE_PAGES", description: locationLabels.PRACTICE_PAGES, count: 4 },
];

export const deliveredCounts: DeliveredCounts = {
	byLocation: deliveredByLocationCounts,
	partlyDelivered: 1,
};

export const withheldByReasonCounts: ReasonCount[] = [
	{ reason: "VOLUME_CAPPED", description: withholdingReasonSentence("VOLUME_CAPPED"), count: 1 },
	{ reason: "ITEM_MERGED", description: withholdingReasonSentence("ITEM_MERGED"), count: 2 },
];

export const quietPracticeReviewOverview: ShownReviewOverview = {
	...practiceReviewOverview,
	buckets: overviewBuckets({
		reviews: NOTHING_PER_DAY,
		checks: NOTHING_PER_DAY,
		feedback: NOTHING_PER_DAY,
	}),
	reviews: { complete: 0, partial: 0, failed: 0, cancelled: 0, running: 0, queued: 0 },
	checks: outcomeCounts(0, 0, 0, 0),
	resultsMarkedIncorrect: 0,
	feedback: ZERO_FEEDBACK,
	practices: [],
};

/**
 * A small range as the server withholds it: whole splits, single counts, chart days and a practice's
 * row read from fewer than five reviews.
 */
export const withheldReviewOverview: ReviewOverview = {
	...practiceReviewOverview,
	buckets: practiceReviewOverview.buckets.map((bucket, day) =>
		day % 4 === 1 ? { ...bucket, reviews: null, checks: null, feedback: null } : bucket,
	),
	reviews: { complete: 8, partial: 0, failed: null, cancelled: 0, running: 1, queued: 0 },
	checks: { met: 21, notMet: null, doesNotApply: null, couldNotDetermine: 0 },
	resultsMarkedIncorrect: null,
	feedback: null,
	practices: [
		...practiceCounts.slice(0, 2).map((counts) => ({
			...counts,
			checks: { ...counts.checks, couldNotDetermine: null },
			resultsMarkedIncorrect: null,
		})),
		...practiceCounts.slice(2, 3).map((counts) => ({
			...counts,
			checks: null,
			resultsMarkedIncorrect: null,
			feedback: null,
		})),
	],
};

export function readyReviewOverview(
	overview: ReviewOverview = practiceReviewOverview,
): OverviewRegionState {
	return { status: "ready", overview, stale: false };
}

/** The same thirty days as the lists' day filters, so a count's link can be read in a story. */
export const reviewOverviewScope: OutcomeScope = {
	from: toDayParam(OVERVIEW_FROM),
	to: toDayParam(new Date(STORY_NOW)),
};

export const practiceReviewTiming: ReviewTiming = {
	from: OVERVIEW_FROM,
	to: new Date(STORY_NOW),
	asked: { count: 40, medianSeconds: 120, p90Seconds: 600 },
	queue: { count: 258, medianSeconds: 26, p90Seconds: 60 },
	preparation: { count: 51, medianSeconds: 20, p90Seconds: 40 },
	model: { count: 51, medianSeconds: 700, p90Seconds: 1080 },
	posted: { count: 14, medianSeconds: 12, p90Seconds: 30 },
	total: { count: 14, medianSeconds: 878, p90Seconds: 1500 },
	totalShares: {
		asked: 120 / 878,
		queue: 26 / 878,
		preparation: 20 / 878,
		model: 700 / 878,
		runUnsplit: 0,
		posted: 12 / 878,
	},
	totalSharesUnavailable: null,
	finished: { count: 51, medianSeconds: 866, p90Seconds: 1490 },
	finishedShares: {
		asked: 120 / 866,
		queue: 26 / 866,
		preparation: 20 / 866,
		model: 700 / 866,
		runUnsplit: 0,
		posted: null,
	},
	finishedSharesUnavailable: null,
	waitingLong: 0,
	finishedAfterMerge: 9,
	finishedAfterMergeStartedByMerge: 0,
};
