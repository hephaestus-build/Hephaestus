import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { type ProblemChange, ProjectReviewComparison } from "./ProjectReviewComparison";

const LINKS = {
	earlierReviewLink: <a href="#earlier" />,
	currentReviewLink: <a href="#current" />,
};

const CHANGES: ProblemChange[] = [
	{
		id: "p1000000-0000-4000-8000-000000000001",
		practiceName: "Name the people the journey serves",
		summary: "The caregiver from the brief has no lane.",
		state: "NEW",
	},
	{
		id: "p1000000-0000-4000-8000-000000000002",
		practiceName: "Back each pain point with evidence",
		summary: "Two pain points cite no interview note.",
		state: "UPDATED",
	},
	{
		id: "p1000000-0000-4000-8000-000000000003",
		practiceName: "Show the moment of decision",
		summary: "The decision step is a single sticky note.",
		state: "UNCHANGED",
	},
	{
		id: "p1000000-0000-4000-8000-000000000004",
		practiceName: "Name the people the journey serves",
		summary: "The second persona has no name.",
		state: "ABSENT",
	},
	{
		id: "p1000000-0000-4000-8000-000000000006",
		practiceName: "Trace the journey",
		summary: "The journey ends before the follow-up.",
		state: "WORK_AND_CHECK_CHANGED",
	},
];

const meta = preview.meta({
	component: ProjectReviewComparison,
	args: { state: { status: "ready", kind: "changes", ...LINKS, changes: CHANGES, partial: false } },
});

/** Problems group by what became of them. */
export const Comparable = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("region", { name: "What changed since the last review" }),
		).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "New in this review (1)" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "No longer present (1)" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Work and check changed (1)" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Earlier review" })).toHaveAttribute(
			"href",
			"#earlier",
		);
		await expect(canvas.getByRole("link", { name: "This review" })).toHaveAttribute(
			"href",
			"#current",
		);
	},
});

/** Only some practices could be compared. */
export const Partial = meta.story({
	args: { state: { status: "ready", kind: "changes", ...LINKS, changes: CHANGES, partial: true } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Only some practices can be compared with the last review."),
		).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", kind: "changes", ...LINKS, changes: [], partial: false } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("There are no problem changes to show.")).toBeVisible();
	},
});

export const FirstReview = meta.story({
	args: { state: { status: "ready", kind: "first" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This is the first review of this work.")).toBeVisible();
	},
});

/** The page names no cause. */
export const NotComparable = meta.story({
	args: { state: { status: "ready", kind: "unavailable" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("This review cannot be compared with the last review."),
		).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("region", { name: "What changed since the last review" }),
		).toBeVisible();
		await expect(canvas.queryByRole("heading", { level: 3 })).toBeNull();
	},
});

export const Error = meta.story({
	args: {
		state: {
			status: "error",
			error: new globalThis.Error("Network error"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The comparison could not load")).toBeVisible();
	},
});
