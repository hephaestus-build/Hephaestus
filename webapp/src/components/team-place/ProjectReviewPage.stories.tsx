import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { LATER_REVIEW_THREAD, REVIEW_THREAD, UNAVAILABLE_REVIEW_THREAD } from "./fixtures";
import {
	type ProjectObservation,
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

const READY: ProjectReviewState = {
	status: "ready",
	review: LATER_REVIEW_THREAD,
	observations: { status: "ready", observations: OBSERVATIONS },
	coverageLink: <a href="#coverage" />,
	// Version 2 has an earlier review in the history, so the page compares the two.
	comparison: {
		status: "ready",
		kind: "changes",
		partial: false,
		changes: [
			{
				id: "p1000000-0000-4000-8000-000000000001",
				practiceName: "Name the people the journey serves",
				summary: "The caregiver from the brief has no lane.",
				state: "NEW",
			},
			{
				id: "p1000000-0000-4000-8000-000000000009",
				practiceName: "Name the people the journey serves",
				summary: "The second persona has no name.",
				state: "ABSENT",
			},
		],
	},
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

/** The newest review shows its observations as text, with the other reviews beside it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Journey map, version 2" }),
		).toBeVisible();
		await expect(
			canvas.getByText("The caregiver from the brief has no lane.", { selector: "li li" }),
		).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: "See what this review covered" }),
		).toHaveAttribute("href", "#coverage");
		await expect(canvas.queryByText(/\b(?:Met|Not met|Critical|Major)\b|agreed/u)).toBeNull();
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
		await expect(
			canvas.queryByRole("heading", { name: "What changed since the last review" }),
		).toBeNull();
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
			observations: { status: "ready", observations: [] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review recorded no observations.")).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" }, reviews: { status: "loading", rows: 3 } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading", { level: 1 })).toBeNull();
	},
});

/** The review loaded, and its observations are still loading. The comparison loads on its own, so it shows its changes. */
export const SectionsLoading = meta.story({
	args: {
		state: { ...READY, observations: { status: "loading" } },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Journey map, version 2" }),
		).toBeVisible();
		const observations = canvas.getByRole("region", { name: "Observations" });
		await expect(within(observations).queryByRole("listitem")).toBeNull();
		await expect(observations).not.toHaveTextContent(/caregiver/u);
		const comparison = canvas.getByRole("region", { name: "What changed since the last review" });
		await expect(comparison).toHaveTextContent("The caregiver from the brief has no lane.");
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
	},
});
