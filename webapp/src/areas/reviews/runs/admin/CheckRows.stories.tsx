import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ReviewCheck } from "@/api/types.gen";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore } from "@/stories/story-clock";
import { levelsOpenedBy } from "@/test/detail-stack";

import { resultSummary } from "@/domain/reviews/check-words";
import { feedbackCounts, reviewChecks } from "@/mocks/fixtures/review-records";
import { CheckRows } from "./CheckRows";

const [firstResult] = reviewChecks;
if (!firstResult) {
	throw new Error("The review fixtures must contain a check");
}

const longContent = {
	...firstResult,
	id: "bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb",
	summary:
		"The review keeps every boundary visible even when the check needs enough words to wrap across a narrow screen twice over",
} satisfies ReviewCheck;

const overAWeek: ReviewCheck[] = reviewChecks.map((check, index) => ({
	...check,
	recordedAt: index < 3 ? hoursBefore(index + 1) : daysBefore(Math.floor(index / 3)),
}));

// Storybook resets args spies between runs; one shared instance is sufficient.
const clearFilters = fn();
const retry = fn();

const TABLE = { name: "Checks" } as const;

const meta = preview.meta({
	component: CheckRows,
	parameters: {
		layout: "padded",
		chromatic: { viewports: [320, 768, 1440] },
	},
	args: {
		state: { status: "ready", checks: reviewChecks },
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", TABLE);
		await expect(
			within(table)
				.getAllByRole("columnheader")
				.map((head) => head.textContent),
		).toEqual(["Recorded", "Check", "Work", "Actions", "Open"]);
		await expect(canvas.getAllByText("Not met · 1 problem")).toHaveLength(4);
		await expect(canvas.getAllByText("Not met · 2 problems")).toHaveLength(3);
		await expect(canvas.getAllByText("Not met · 3 problems")).toHaveLength(1);
		await expect(canvas.queryByRole("button", { name: /^Not met/u })).not.toBeInTheDocument();
		await expect(canvas.getAllByText("2 problems")).toHaveLength(3);
		canvas.getByText("Does not apply");
		canvas.getByText("Critical");
		await expect(canvas.queryByText("Minor")).not.toBeInTheDocument();
		await expect(canvas.queryByText("Trivial")).not.toBeInTheDocument();
		await expect(canvas.getAllByText("Backfilled")).toHaveLength(2);
		const open = canvas
			.getAllByRole("link", { name: /^Open check /u })
			.find(
				(link) =>
					link
						.getAttribute("aria-label")
						?.includes(resultSummary({ summary: firstResult.summary ?? undefined })) === true,
			);
		await expect(open === undefined ? [] : levelsOpenedBy(open)).toEqual([
			`check:${firstResult.id}`,
		]);
	},
});

export const ManyDays = meta.story({
	args: { state: { status: "ready", checks: overAWeek } },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		const days = within(canvas.getByRole("table", TABLE)).getAllByRole("rowheader");
		await expect(days.length).toBeGreaterThan(2);
	},
});

export const CouldNotDetermine = meta.story({
	args: {
		state: {
			status: "ready",
			checks: [
				{
					...firstResult,
					outcome: "COULD_NOT_DETERMINE",
					severity: null,
					problemCount: 0,
					summary: "The captured discussion leaves the chosen approach ambiguous",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("Could not determine");
		await expect(canvas.queryByText("Critical")).not.toBeInTheDocument();
	},
});

export const NoFeedbackCounts = meta.story({
	args: {
		state: {
			status: "ready",
			checks: [{ ...firstResult, feedback: feedbackCounts(["UNCONFIRMED"]) }],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("1 unconfirmed")).toBeNull();
		await expect(canvas.queryByText("No feedback")).toBeNull();
	},
});

export const OneLinkPerRow = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		const rows = within(canvas.getByRole("table", TABLE))
			.getAllByRole("row")
			.filter((row) => within(row).queryAllByRole("cell").length > 0);
		await expect(rows).toHaveLength(reviewChecks.length);
		for (const row of rows) {
			await expect(within(row).getAllByRole("link")).toHaveLength(1);
			await expect(
				within(row)
					.getAllByRole("button")
					.map((button) => button.getAttribute("aria-label")?.slice(0, 17)),
			).toEqual(["Actions for check"]);
		}
		await expect(
			canvas.queryByRole("link", { name: /^Thin controllers/u }),
		).not.toBeInTheDocument();
		await expect(canvas.getAllByText("Thin controllers").length).toBeGreaterThan(0);
	},
});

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

/** A table a little wider than where rows stop stacking: the Check keeps room beside Work. */
export const ALittleWiderThanStacked = meta.story({
	decorators: [
		(Story) => (
			<div className="w-180">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		const check = within(canvas.getByRole("table", TABLE)).getByRole("columnheader", {
			name: "Check",
		});
		await expect(check.getBoundingClientRect().width).toBeGreaterThanOrEqual(200);
	},
});

export const LongContent = meta.story({
	args: { state: { status: "ready", checks: [longContent] } },
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});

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
			within(canvas.getByRole("table", TABLE)).getByText("No checks listed"),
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
			error: { status: 500, detail: "The check index is unavailable." },
			onRetry: retry,
		},
	},
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("We could not load checks");
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retry).toHaveBeenCalled();
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		canvas.getByRole("table", TABLE);
	},
});

export const Tracked = meta.story({
	parameters: {
		router: {
			initialUrl: `/?checkId=${firstResult.id}&reviewId=${firstResult.reviewId}&selected=true`,
		},
	},
	play: async ({ canvas, userEvent }) => {
		const tracked = canvas
			.getAllByRole("row")
			.filter((row) => row.dataset.variant === "highlighted");
		await expect(tracked).toHaveLength(1);
		for (const row of tracked) {
			await userEvent.click(within(row).getByRole("button", { name: /^Actions for check /u }));
		}
		await expect(
			within(await screen.findByRole("menu")).getByRole("menuitem", { name: /^Stop tracking/u }),
		).toBeVisible();
	},
});

const withoutSummary = { ...firstResult, summary: null, withheld: false };

export const WithheldCheck = meta.story({
	args: {
		state: {
			status: "ready",
			checks: [{ ...withoutSummary, withheld: true, problems: [] }],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("This Check is withheld because its sources may not be used here."),
		).toBeVisible();
		const link = canvas.getByRole("link", {
			name: /Open check This Check is withheld/u,
		});
		await expect(levelsOpenedBy(link)).toEqual([`check:${firstResult.id}`]);
	},
});

export const CheckWithoutSummary = meta.story({
	args: { state: { status: "ready", checks: [withoutSummary] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This check has no summary.")).toBeVisible();
		await expect(canvas.queryByText(/withheld/u)).toBeNull();
	},
});

export const RetryPending = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
