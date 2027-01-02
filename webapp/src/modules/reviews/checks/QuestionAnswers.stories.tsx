import { expect, fn, waitFor } from "storybook/test";

import preview from "#.storybook/preview";
import type { QuestionCheck } from "@/api/types.gen";
import { reviewItem, trackerIssue } from "@/mocks/fixtures/review-items";
import { daysBefore } from "@/stories/story-clock";

import { RUBRIC } from "./fixtures";
import { QuestionAnswers } from "./QuestionAnswers";

const QUESTION = RUBRIC.question;

function check(id: string, fields: Partial<QuestionCheck> = {}): QuestionCheck {
	return {
		id,
		reviewId: `review-${id}`,
		work: reviewItem,
		question: QUESTION,
		status: "ANSWERED",
		answer: "Clear",
		interpretation: "MET",
		occurredAt: daysBefore(1),
		reviewedAt: daysBefore(1),
		...fields,
	};
}

const CHECKS = [
	check("1", { partType: "changed_file", partKey: "server/MemberLookup.java" }),
	check("2", {
		work: trackerIssue,
		answer: "Partly clear",
		interpretation: "PARTLY_MET",
		occurredAt: daysBefore(3),
	}),
];

const PAGE = { status: "ready", hasMore: false, isLoadingMore: false, onLoadMore: fn() } as const;

const meta = preview.meta({
	component: QuestionAnswers,
	parameters: { layout: "padded" },
	args: { workspaceSlug: "aet", question: QUESTION, state: { ...PAGE, rows: CHECKS } },
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: `Answers: ${QUESTION}` });
		await expect(list.children).toHaveLength(2);
		await expect(canvas.getByText("File server/MemberLookup.java")).toBeVisible();
		await expect(canvas.getByText("Partly clear")).toBeVisible();
		await expect(canvas.getAllByRole("link", { name: /^Open review of /u })).toHaveLength(2);
		await expect(canvas.queryByText(/Asked at the time/u)).not.toBeInTheDocument();
	},
});

export const Measurement = meta.story({
	args: {
		state: {
			...PAGE,
			rows: [
				check("1", {
					answer: undefined,
					interpretation: undefined,
					value: 0,
					total: 12,
					unit: "review threads",
				}),
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review threads: 0 of 12")).toBeVisible();
	},
});

/** Neither of the two is an answer, and neither reads as a problem. */
export const WithoutAnswer = meta.story({
	args: {
		state: {
			...PAGE,
			rows: [
				check("1", { status: "NOT_APPLICABLE", answer: undefined, interpretation: undefined }),
				check("2", {
					status: "INCONCLUSIVE",
					inconclusiveReason: "EVALUATORS_DISAGREE",
					answer: undefined,
					interpretation: undefined,
				}),
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Does not apply")).toBeVisible();
		await expect(canvas.getByText("Could not determine")).toBeVisible();
		await expect(
			canvas.getByText("The evaluations gave different answers, so there is no answer."),
		).toBeVisible();
	},
});

/** The answer keeps the words that it was given for, and says why it stands no more. */
export const NoLongerCounts = meta.story({
	args: {
		state: {
			...PAGE,
			rows: [
				check("1", {
					question: "Is each review comment clear?",
					endReason: "SUBJECT_CHANGED",
				}),
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Is each review comment clear?")).toBeVisible();
		await expect(
			canvas.getByText("The work changed after this answer, so the answer no longer counts."),
		).toBeVisible();
	},
});

export const MorePages = meta.story({
	args: { state: { ...PAGE, rows: CHECKS, hasMore: true, onLoadMore: fn() } },
	play: async ({ args, canvas, userEvent }) => {
		const { state } = args;
		const onLoadMore = "onLoadMore" in state ? state.onLoadMore : undefined;
		await expect(onLoadMore).not.toHaveBeenCalled();
		await userEvent.click(canvas.getByRole("button", { name: "Show earlier answers" }));
		await expect(onLoadMore).toHaveBeenCalledOnce();
	},
});

export const LoadingMore = meta.story({
	args: { state: { ...PAGE, rows: CHECKS, hasMore: true, isLoadingMore: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Partly clear")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Loading…" })).toBeVisible();
	},
});

/** The reader can open none of the newest work. The list goes on by itself and does not say that it is empty. */
export const FirstPageWithoutAnswers = meta.story({
	args: { state: { ...PAGE, rows: [], hasMore: true, onLoadMore: fn() } },
	play: async ({ args, canvas }) => {
		const { state } = args;
		await waitFor(async () => expect("onLoadMore" in state && state.onLoadMore).toHaveBeenCalled());
		await expect(canvas.queryByText("No answers in this time")).not.toBeInTheDocument();
	},
});

export const NextPageFailed = meta.story({
	args: {
		state: { ...PAGE, rows: CHECKS, hasMore: true, loadMoreError: new Error("No connection") },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load earlier answers")).toBeVisible();
		await expect(canvas.getByText("Partly clear")).toBeVisible();
	},
});

export const RefreshFailed = meta.story({
	args: {
		state: {
			...PAGE,
			rows: CHECKS,
			refreshFailure: { error: new Error("No connection"), pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not refresh the answers")).toBeVisible();
		await expect(canvas.getByText("Partly clear")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: { ...PAGE, rows: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No answers in this time")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading answers…");
	},
});

const onRetry = fn();

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("No connection"), pending: false, onRetry },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load the answers")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /retry|try again/iu }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
