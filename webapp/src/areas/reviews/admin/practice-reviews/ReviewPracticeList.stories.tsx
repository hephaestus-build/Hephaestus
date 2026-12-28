import { expect, fn, type screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ReviewDetail, ReviewPractice, ReviewTrace } from "@/api/types.gen";
import { WITHHELD_CONTENT } from "@/areas/reviews/vocabulary/review-content-state";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { levelsOpenedBy } from "@/test/detail-stack";

import {
	resultCounts,
	reviewDetailCompleted,
	reviewDetailTimed,
	reviewTraceOf,
	withheldReview,
} from "./fixtures";
import { NO_RECORD_OF_ITS_RUN, REUSED_OBSERVATION } from "./review-practices";
import { ReviewPracticeList, type ReviewPracticeListProps } from "./ReviewPracticeList";

const { createdAt } = reviewDetailCompleted;
const after = (seconds: number) => new Date(createdAt.getTime() + seconds * 1000);

const timed = reviewDetailTimed;

const [first, second] = timed.practices;
if (first === undefined || second === undefined) {
	throw new Error("The completed review must have two practices");
}

const contentOf = (review: ReviewDetail): NonNullable<ReviewTrace["content"]> => {
	const { content } = reviewTraceOf(review);
	if (content === null) {
		throw new Error("The trace of a shown review has content");
	}
	return content;
};

const traced = (
	over: Partial<NonNullable<ReviewTrace["content"]>> = {},
): NonNullable<ReviewPracticeListProps["trace"]> => ({
	status: "ready",
	trace: { ...reviewTraceOf(timed), content: { ...contentOf(timed), ...over } },
});

/** Feedback on the work that rests on the observation of the first practice. */
const feedbackOnFirst = (
	over: Partial<NonNullable<ReviewTrace["content"]>["feedback"]["onWork"][number]>,
) => {
	const content = contentOf(timed);
	const result = content.results.shown.find((shown) => shown.practiceSlug === first.practiceSlug);
	return traced({
		feedback: {
			loaded: true,
			onPracticePage: [],
			onWork: [
				{
					id: "77777777-7777-4777-8777-777777777701",
					resultIds: result === undefined ? [] : [result.id],
					state: "DELIVERED",
					deliveredAt: after(200),
					text: null,
					textHidden: false,
					comments: [],
					...over,
				},
			],
		},
	});
};

const withPractices = (...practices: Partial<ReviewPractice>[]): ReviewDetail => ({
	...timed,
	practices: practices.map((practice, index) => ({
		...first,
		practiceSlug: `p${index}`,
		...practice,
	})),
});

const rowOf = (canvas: Pick<typeof screen, "getByRole">, name: string) => {
	const row = canvas.getByRole("rowheader", { name }).closest("tr");
	if (row === null) {
		throw new Error(`${name} has no row`);
	}
	return within(row);
};

const meta = preview.meta({
	component: ReviewPracticeList,
	parameters: { layout: "padded" },
	args: { workspaceSlug: "demo", review: timed, trace: traced() },
	argTypes: { review: { control: false }, trace: { control: false } },
});

/** Each observation says what it is and opens, with the feedback that rests on it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const row = rowOf(canvas, first.practiceName);
		await expect(
			levelsOpenedBy(
				row.getByRole("link", { name: "The controller delegates before it does anything else" }),
			),
		).toStrictEqual(["result:55555555-5555-5555-5555-555555555555"]);
	},
});

/** The comment opens on the work, in a new tab. The feedback itself opens over the review. */
export const CommentOnTheWork = meta.story({
	args: {
		trace: feedbackOnFirst({
			comments: [
				{
					kind: "SUMMARY",
					state: "POSTED",
					postedAt: after(200),
					url: "https://github.com/hephaestus-build/hephaestus/pull/1423#issuecomment-1",
				},
			],
		}),
	},
	play: async ({ canvas }) => {
		const row = rowOf(canvas, first.practiceName);
		await expect(row.getByRole("link", { name: /^Open the comment/u })).toHaveAttribute(
			"href",
			"https://github.com/hephaestus-build/hephaestus/pull/1423#issuecomment-1",
		);
		await expect(
			levelsOpenedBy(row.getByRole("link", { name: "Feedback on the work: delivered" })),
		).toStrictEqual(["feedback:77777777-7777-4777-8777-777777777701"]);
	},
});

/** One comment is on the work and another failed, so the feedback neither arrived nor failed as a whole. */
export const FeedbackPartlyDelivered = meta.story({
	args: { trace: feedbackOnFirst({ state: "FAILED" }) },
	play: async ({ canvas }) => {
		await expect(
			rowOf(canvas, first.practiceName).getByText("Feedback on the work: partly delivered"),
		).toBeVisible();
	},
});

/** A removed comment says that it is gone, not who removed it or why. */
export const CommentRemoved = meta.story({
	args: {
		trace: feedbackOnFirst({
			comments: [{ kind: "SUMMARY", state: "REMOVED", postedAt: after(200), url: null }],
		}),
	},
	play: async ({ canvas }) => {
		const row = rowOf(canvas, first.practiceName);
		await expect(row.getByText("Comment removed")).toBeVisible();
		await expect(row.queryByRole("link", { name: /^Open the comment/u })).toBeNull();
	},
});

/** Withheld feedback stands beside its observation. A withheld practice has none, and the list tells them apart. */
export const FeedbackWithheld = meta.story({
	args: { trace: feedbackOnFirst({ state: "WITHHELD", deliveredAt: null }) },
	play: async ({ canvas }) => {
		await expect(
			rowOf(canvas, first.practiceName).getByText("Feedback on the work: withheld"),
		).toBeVisible();
		await expect(canvas.getByRole("rowheader", { name: "Withheld (1)" })).toBeVisible();
		await expect(canvas.getByText(/Feedback delivery is tracked separately\./u)).toBeVisible();
	},
});

/** The list stands alone while the trace loads. */
export const TraceLoading = meta.story({
	args: { trace: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(rowOf(canvas, first.practiceName).getByText("Met")).toBeVisible();
		await expect(canvas.getByText("Loading results and feedback…")).toBeVisible();
	},
});

const retry = fn();

export const TraceFailed = meta.story({
	args: { trace: { status: "error", pending: false, error: { status: 500 }, onRetry: retry } },
	play: async ({ canvas, userEvent }) => {
		await expect(rowOf(canvas, first.practiceName).getByText("Met")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});

/** Feedback that could not be loaded is not the same as no feedback. */
export const FeedbackNotLoaded = meta.story({
	args: { trace: traced({ feedback: { loaded: false, onWork: [], onPracticePage: [] } }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Couldn’t load the feedback on these results\./u)).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "The controller delegates before it does anything else" }),
		).toBeVisible();
	},
});

/** Evidence that nobody may read any more takes the sentence with it, and the outcome stays. */
export const EvidenceNoLongerAvailable = meta.story({
	args: {
		trace: traced({
			results: {
				total: 2,
				shown: contentOf(timed).results.shown.map((result) => ({
					...result,
					evidenceHidden: true,
					summary: null,
				})),
			},
		}),
	},
	play: async ({ canvas }) => {
		const row = rowOf(canvas, first.practiceName);
		await expect(row.getByText(WITHHELD_CONTENT.UNAVAILABLE)).toBeVisible();
		await expect(row.getByText("Met")).toBeVisible();
	},
});

/** The trace holds the first 200 observations. An observation beyond them keeps its outcome, and the list says so. */
export const MoreObservationsThanTheTraceHolds = meta.story({
	args: { trace: traced({ results: { shown: [], total: 1240 } }) },
	play: async ({ canvas }) => {
		await expect(rowOf(canvas, first.practiceName).getByText("Met")).toBeVisible();
		await expect(
			canvas.getByText(/(?:isn’t described here|results in this review)\. Select an outcome/u),
		).toBeVisible();
	},
});

/** The trace has no reused observation, so the list must not send the reader to look for it. */
export const ReusedInAScan = meta.story({
	args: {
		trace: traced({ results: { shown: [], total: 0 } }),
		review: {
			...withPractices({
				practiceName: "Nothing changed",
				status: "WITHHELD",
				reason: "NOT_RUN",
				level: "ITEM",
				results: resultCounts(["MET"]),
				itemCounts: { listed: 1, reviewed: 1, reused: 1, withheld: 0, notReviewed: 0 },
			}),
			kind: "SCAN",
			runtime: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(REUSED_OBSERVATION)).toBeVisible();
		await expect(
			canvas.queryByText(/isn’t described here|Details are unavailable|no record|did not get to/u),
		).toBeNull();
	},
});

/** The end of a scan marks an open practice as done, which must not read as a run without an observation. */
export const LostInAScan = meta.story({
	args: {
		trace: undefined,
		review: {
			...withPractices({
				practiceName: "Started, then lost",
				status: "DONE",
				level: "ITEM",
				results: resultCounts([]),
				itemCounts: { listed: 1, reviewed: 0, reused: 0, withheld: 0, notReviewed: 1 },
			}),
			kind: "SCAN",
			status: "FAILED",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(NO_RECORD_OF_ITS_RUN)).toBeVisible();
		await expect(canvas.queryByText("No result")).toBeNull();
	},
});

/** A requested review keeps what an earlier one observed where nothing changed. */
export const ReusedObservation = meta.story({
	args: {
		trace: undefined,
		review: withPractices({
			practiceName: "Nothing changed",
			status: "DONE",
			results: resultCounts([]),
			itemCounts: { listed: 1, reviewed: 1, reused: 1, withheld: 0, notReviewed: 0 },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(REUSED_OBSERVATION)).toBeVisible();
		await expect(canvas.queryByText(NO_RECORD_OF_ITS_RUN)).toBeNull();
	},
});

const RUNNING_SINCE = minutesBefore(3);

/** The practices that wait already stand in the list. */
export const Running = meta.story({
	args: {
		trace: undefined,
		review: {
			...withPractices(
				{
					practiceName: "Runs now",
					status: "RUNNING",
					results: resultCounts([]),
				},
				{ practiceName: "Waits", status: "QUEUED", results: resultCounts([]) },
			),
			status: "RUNNING",
			createdAt: RUNNING_SINCE,
			completedAt: null,
			runtime: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("row", { name: "Runs now Being reviewed now." })).toBeVisible();
		await expect(canvas.queryByText(/no record/u)).toBeNull();
	},
});

/** Without the right to read them, the list says that they are not shown, never that there are none. */
export const Hidden = meta.story({
	args: { trace: undefined, review: withheldReview(timed, "HIDDEN") },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(WITHHELD_CONTENT.HIDDEN)).toBeVisible();
	},
});

export const NoPracticeReached = meta.story({
	args: { trace: undefined, review: { ...timed, practices: [] } },
});

export const Phone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
