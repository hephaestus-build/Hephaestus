import { EllipsisIcon } from "lucide-react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";

import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore } from "@/stories/story-clock";
import { levelsOpenedBy } from "@/test/detail-stack";

import { reviewFeedback } from "@/mocks/fixtures/review-records";
import { FeedbackReviewChecks } from "./FeedbackReviewChecks";

const [firstFeedback] = reviewFeedback;
if (!firstFeedback) {
	throw new Error("The review fixtures must contain a piece of feedback");
}

/** Storybook resets a spy that appears in `args` between runs, so one instance is enough. */
const clearFilters = fn();
const retry = fn();

const TABLE = { name: "Feedback" } as const;

/** Seven rows over three days, the newest first. */
const overSeveralDays = Array.from({ length: 7 }, (_row, index) => ({
	...firstFeedback,
	id: `several-days-${index}`,
	deliveredAt: index < 3 ? hoursBefore(index + 1) : daysBefore(Math.floor(index / 3)),
}));

/**
 * The Feedback stream, drawn as the Reviews table: one body per day under its heading, then the time
 * of delivery, the work, who it was for and whether Hephaestus took the comment back. The whole row
 * opens the feedback's sheet; its menu and its link end it.
 */
const meta = preview.meta({
	component: FeedbackReviewChecks,
	parameters: {
		layout: "padded",
		chromatic: { viewports: [320, 768, 1440] },
	},
	args: {
		state: { status: "ready", feedback: reviewFeedback },
		rowActions: (_feedback, name) => (
			<Button variant="quiet" size="icon-sm" aria-label={`Actions for ${name}`}>
				<EllipsisIcon />
			</Button>
		),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("table", TABLE))
				.getAllByRole("columnheader")
				.map((head) => head.textContent),
		).toEqual(["Delivered", "Work", "Developer", "Status", "Actions", "Open"]);
		await expect(canvas.getAllByRole("button", { name: /^Actions for feedback /u })).toHaveLength(
			reviewFeedback.length,
		);
		await expect(canvas.queryByRole("link", { name: "a review" })).not.toBeInTheDocument();
		await expect(canvas.getAllByRole("link")).toHaveLength(reviewFeedback.length);
		const names = canvas
			.getAllByRole("link", { name: /^Open feedback for /u })
			.map((link) => link.getAttribute("aria-label") ?? "");
		await expect(names).toHaveLength(reviewFeedback.length);
		await expect(names.filter((name) => name.includes(", Withdrawn, "))).toHaveLength(1);
		await expect(names.filter((name) => name.includes(", Delivered, "))).toHaveLength(
			reviewFeedback.length - 1,
		);
		// A row opens its feedback over the list rather than navigating away from it.
		await expect(canvas.getAllByRole("link").map(levelsOpenedBy)).toContainEqual([
			`feedback:${firstFeedback.id}`,
		]);
	},
});

/** Several days of feedback: one heading per day, newest first, and each row carries only its time. */
export const ManyDays = meta.story({
	args: { state: { status: "ready", feedback: overSeveralDays } },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		const days = within(canvas.getByRole("table", TABLE)).getAllByRole("rowheader");
		await expect(days.length).toBeGreaterThan(2);
	},
});

/** On a phone the table scrolls sideways in its frame; the page does not. */
export const Narrow = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		canvas.getByRole("table", TABLE);
		await expectNoPageOverflow();
	},
});

/** The head stands and the rows wait in their shape, so nothing jumps when they arrive. */
export const Loading = meta.story({
	args: { state: { status: "loading" } },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", TABLE)).toHaveAttribute("aria-busy", "true");
	},
});

export const Empty = meta.story({
	args: { state: { status: "empty", filtered: false } },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("table", TABLE)).getByText("No feedback listed"),
		).toBeVisible();
	},
});

export const FilteredToNothing = meta.story({
	args: { state: { status: "empty", filtered: true, onClearFilters: clearFilters } },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Clear all filters" }));
		await expect(clearFilters).toHaveBeenCalled();
	},
});

export const LoadFailed = meta.story({
	args: {
		state: {
			status: "error",
			pending: false,
			error: { status: 500, detail: "The feedback index is unavailable." },
			onRetry: retry,
		},
	},
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("We could not load feedback");
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalled();
	},
});

/** The status icons and the day headings keep their contrast on dark. */
export const Dark = meta.story({
	globals: { theme: "dark" },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		canvas.getByRole("table", TABLE);
	},
});

/** The lists are narrowed to one piece of feedback, and its row is tinted. */
export const Tracked = meta.story({
	args: { trackedId: firstFeedback.id },
	play: async ({ canvas }) => {
		const tracked = canvas
			.getAllByRole("row")
			.filter((row) => row.dataset.variant === "highlighted");
		await expect(tracked).toHaveLength(1);
	},
});
