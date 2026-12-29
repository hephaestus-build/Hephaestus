import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { daysAgo, story, WORKSPACE } from "#screenshot-story";
import type { ReviewPracticeCounts } from "@/api/types.gen";
import { PracticeReviewPeriods } from "./PracticeReviewPeriods";

const { practice } = story.feedback.verify;
const result = {
	practiceSlug: practice.slug,
	practiceName: practice.name,
	group: null,
	results: { met: 23, notMet: 6, couldNotDetermine: 5, doesNotApply: 0 },
	resultsMarkedIncorrect: 5,
	feedback: {
		delivered: 8,
		withheld: 5,
		ready: 0,
		rejected: 0,
		failed: 0,
		replaced: 0,
		unconfirmed: 0,
	},
} satisfies ReviewPracticeCounts;

const earlier = { from: new Date(daysAgo(60)), to: new Date(daysAgo(30)) };
const latest = { from: new Date(daysAgo(30)), to: new Date(daysAgo(0)) };
const meta = preview.meta({
	component: PracticeReviewPeriods,
	parameters: { layout: "padded" },
	args: {
		workspaceSlug: WORKSPACE,
		practiceSlug: practice.slug,
		state: {
			status: "ready",
			previous: { ...earlier, reviews: { ...result, results: { ...result.results, met: 12 } } },
			current: { ...latest, reviews: result },
		},
	},
});

export const WithResults = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Previous 30 days" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "34 results" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "23 results" })).toBeVisible();
		await expect(canvas.getAllByRole("link", { name: "13 feedback" })).toHaveLength(2);
		await expect(canvas.getByText("79% met among 29 decided results")).toBeVisible();
	},
});

export const HiddenCounts = meta.story({
	args: {
		state: {
			status: "ready",
			previous: { ...earlier, reviews: undefined },
			current: {
				...latest,
				reviews: { ...result, results: null, feedback: null, resultsMarkedIncorrect: null },
			},
		},
	},
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No results in 30 days")).toBeVisible();
		await expect(canvas.getByText("Results hidden", { exact: true })).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const ReadError = meta.story({
	args: {
		state: { status: "error", error: { status: 503 }, pending: false, onRetry: () => undefined },
	},
});
