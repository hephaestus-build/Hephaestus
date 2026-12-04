import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { LATER_REVIEW_THREAD, REVIEW_THREAD, UNAVAILABLE_REVIEW_THREAD } from "./fixtures";
import {
	type ProjectObservation,
	type ProjectProblemChange,
	ProjectReviewPage,
	type ProjectReviewState,
} from "./ProjectReviewPage";

const OBSERVATIONS: ProjectObservation[] = [
	{
		id: "o1000000-0000-4000-8000-000000000001",
		practiceName: "Name the people the journey serves",
		summary: "The map names its persona but not the second user group from the brief.",
		problems: [
			{
				id: "p1000000-0000-4000-8000-000000000001",
				summary: "The caregiver from the brief has no lane.",
			},
		],
	},
	{
		id: "o1000000-0000-4000-8000-000000000002",
		practiceName: "Back each pain point with evidence",
		summary: "Every pain point cites an interview note.",
		problems: [],
	},
];

const CHANGES: ProjectProblemChange[] = [
	{
		problemId: "p1000000-0000-4000-8000-000000000001",
		change: "NEW",
		practiceName: "Name the people the journey serves",
		summary: "The caregiver from the brief has no lane.",
	},
	{
		problemId: "p0900000-0000-4000-8000-000000000003",
		change: "ABSENT",
		practiceName: "Back each pain point with evidence",
		summary: "The checkout pain point cites no source.",
	},
];

const READY: ProjectReviewState = {
	status: "ready",
	review: LATER_REVIEW_THREAD,
	observations: { status: "ready", observations: OBSERVATIONS, more: false },
	changes: { status: "ready", changes: CHANGES, unchanged: 1 },
	coverageLink: <a href="#coverage" />,
};

const meta = preview.meta({
	component: ProjectReviewPage,
	parameters: { layout: "fullscreen" },
	tags: ["autodocs"],
	args: {
		state: READY,
		reviews: { status: "ready", threads: [LATER_REVIEW_THREAD, REVIEW_THREAD] },
		reviewLink: (thread) => <a href={`#${thread.reviewId}`} />,
	},
});

/** The newest review: its observations as text, what changed since the last review, and the other reviews beside it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Journey map, version 2" }),
		).toBeVisible();
		await expect(
			canvas.getByText("The caregiver from the brief has no lane.", { selector: "li li" }),
		).toBeVisible();
		await expect(canvas.getByText(/No longer found/u)).toBeVisible();
		await expect(canvas.getByText("1 problem is unchanged since the last review.")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "See what this review covered" })).toBeVisible();
		await expect(canvas.queryByText(/\b(?:Met|Not met|Critical|Major)\b|agreed/u)).toBeNull();
	},
});

/** The first review of the work has nothing to compare with. */
export const FirstReview = meta.story({
	args: { state: { ...READY, review: REVIEW_THREAD, changes: { status: "first" } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/first review of this work/u)).toBeVisible();
	},
});

/** Two reviews that cannot be compared say so, and never why. */
export const NotComparable = meta.story({
	args: { state: { ...READY, changes: { status: "not-comparable" } } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("This review cannot be compared with the last one."),
		).toBeVisible();
	},
});

/** A review whose version is no longer available shows no observations and does not say why. */
export const VersionUnavailable = meta.story({
	args: {
		state: { ...READY, review: UNAVAILABLE_REVIEW_THREAD },
		reviews: { status: "ready", threads: [LATER_REVIEW_THREAD, UNAVAILABLE_REVIEW_THREAD] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 1, name: "Version 1" })).toBeVisible();
		await expect(canvas.queryByRole("heading", { name: "Observations" })).toBeNull();
		await expect(canvas.queryByRole("link", { name: "See what this review covered" })).toBeNull();
	},
});

/** The work that the review read ended after the page loaded the review. */
export const EvidenceGone = meta.story({
	args: { state: { ...READY, observations: { status: "gone" } } },
	play: async ({ canvas }) => {
		const observations = canvas.getByRole("region", { name: "Observations" });
		await expect(observations).toHaveTextContent("Evidence no longer available");
	},
});

export const Empty = meta.story({
	args: {
		state: {
			...READY,
			observations: { status: "ready", observations: [], more: false },
			changes: { status: "ready", changes: [], unchanged: 0 },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review recorded no observations.")).toBeVisible();
		await expect(canvas.getByText(/No problem is new, changed or no longer found/u)).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" }, reviews: { status: "loading", rows: 3 } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { level: 1 })).toBeNull();
	},
});

/** The review loaded, and its observations and changes are still on their way. */
export const SectionsLoading = meta.story({
	args: {
		state: { ...READY, observations: { status: "loading" }, changes: { status: "loading" } },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Journey map, version 2" }),
		).toBeVisible();
		await expect(canvas.queryByText(/caregiver/u)).toBeNull();
	},
});

export const Error = meta.story({
	args: {
		state: { status: "error", error: new globalThis.Error("Network error"), onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review could not load")).toBeVisible();
	},
});

/** The review loaded, and one of its sections failed: the rest of the page stays. */
export const SectionError = meta.story({
	args: {
		state: {
			...READY,
			observations: {
				status: "error",
				error: new globalThis.Error("Network error"),
				onRetry: fn(),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Observations could not load")).toBeVisible();
		await expect(canvas.getByText(/No longer found/u)).toBeVisible();
	},
});
