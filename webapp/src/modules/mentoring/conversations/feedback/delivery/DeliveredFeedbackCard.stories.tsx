import type { StoryContext } from "@storybook/react-vite";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";

import {
	deliveredByToolCounts,
	practiceReviewOverview,
	readyReviewOverview,
	reviewOverviewScope,
} from "@/mocks/fixtures/review-overview";
import { DeliveredFeedbackCard } from "./DeliveredFeedbackCard";

const TABLE = { name: "Delivered by tool" } as const;

/** The rows as "label: count", in their order. */
function rowsOf(canvas: StoryContext["canvas"]) {
	return [...canvas.getByRole("table", TABLE).querySelectorAll("tr")].map(
		(row) =>
			`${row.querySelector("th")?.textContent ?? ""}: ${row.querySelector("td")?.textContent ?? ""}`,
	);
}

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: DeliveredFeedbackCard,
	decorators: [
		(Story) => (
			<div className="flex max-w-xl">
				<Story />
			</div>
		),
		withStandardPage,
	],
	args: {
		workspaceSlug: "demo",
		scope: reviewOverviewScope,
		range: { label: "Last 30 days", during: "in the last 30 days" },
		overview: readyReviewOverview(),
		delivered: { status: "ready", counts: deliveredByToolCounts, stale: false },
	},
	argTypes: {
		overview: { control: false },
		delivered: { control: false },
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(rowsOf(canvas)).toEqual(["GitHub: 9", "GitLab: 5"]);
		const link = canvas.getByRole<HTMLAnchorElement>("link", { name: "9, GitHub" });
		const url = new URL(link.href);
		await expect(url.pathname).toBe("/w/demo/admin/practices/reviews/feedback");
		await expect(Object.fromEntries(url.searchParams)).toEqual({
			from: reviewOverviewScope.from,
			to: reviewOverviewScope.to,
			tool: "GITHUB",
		});
	},
});

/** A tool that this build does not know is counted, but no filter selects it. */
export const AnotherTool = meta.story({
	args: {
		delivered: {
			status: "ready",
			counts: [...deliveredByToolCounts, { tool: "NOT_KNOWN_TO_THIS_BUILD", count: 1 }],
			stale: false,
		},
	},
	play: async ({ canvas }) => {
		await expect(rowsOf(canvas)).toContain("Another tool: 1");
		await expect(canvas.queryByRole("link", { name: /Another tool/u })).toBeNull();
	},
});

export const NothingYet = meta.story({
	args: {
		overview: readyReviewOverview({ ...practiceReviewOverview, feedback: { delivered: 0 } }),
		delivered: { status: "ready", counts: [], stale: false },
	},
	play: async ({ canvas }) => {
		canvas.getByText("Nothing delivered in the last 30 days");
		// No count opens an empty list; only the title opens the Feedback tab, as on every card.
		await expect(canvas.getAllByRole("link").map((link) => link.textContent)).toStrictEqual([
			"Delivered by tool",
		]);
	},
});

export const Loading = meta.story({
	args: { delivered: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading delivered feedback by tool…");
	},
});

export const LoadFailed = meta.story({
	args: { delivered: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		canvas.getByText("We could not load delivered feedback by tool");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

export const RetryPending = meta.story({
	args: { delivered: { status: "error", error: { status: 503 }, onRetry: fn(), pending: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The counts on hand belong to the range before, so the card waits for the new ones. */
export const Stale = meta.story({
	args: { delivered: { status: "ready", counts: deliveredByToolCounts, stale: true } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading delivered feedback by tool…");
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});

/** Fresh counts wait while the overview still shows the previous range. */
export const RangeUpdating = meta.story({
	args: { overview: { status: "ready", overview: practiceReviewOverview, stale: true } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading delivered feedback by tool…");
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});

/** The overview withholds the figure, so the counts by tool are not shown either. */
export const NotShown = meta.story({
	args: {
		overview: readyReviewOverview({ ...practiceReviewOverview, feedback: { delivered: null } }),
	},
	play: async ({ canvas }) => {
		canvas.getByText("Not shown");
		await expect(canvas.queryByRole("table")).toBeNull();
	},
});

export const Narrow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvasElement }) => {
		await expectNoPageOverflow();
		await expectTablesScrollInPlace(canvasElement);
	},
});

export const Dark = meta.story({
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "9, GitHub" })).toBeVisible();
	},
});
