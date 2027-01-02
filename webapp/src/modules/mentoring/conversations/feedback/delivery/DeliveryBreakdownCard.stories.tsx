import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";

import {
	deliveredCounts,
	practiceReviewOverview,
	readyReviewOverview,
	reviewOverviewScope,
	withheldByReasonCounts,
} from "@/mocks/fixtures/review-overview";
import type { ReviewListTarget } from "@/modules/reviews/history/shared/review-list-target";
import type { ReviewCountState } from "@/modules/reviews/history/shared/review-states";
import { DeliveryBreakdownCard } from "./DeliveryBreakdownCard";

const FAILED_DELIVERIES: ReviewListTarget = {
	list: "feedback",
	search: {
		from: reviewOverviewScope.from,
		to: reviewOverviewScope.to,
		state: ["FAILED"],
	},
};

function counted(total: number, stale = false): ReviewCountState {
	return { status: "ready", total: { count: total, missing: 0 }, stale };
}

/** A split's rows as "label: count", in their order. */
function rowsOf(canvas: StoryContext["canvas"], label: string) {
	return [...canvas.getByRole("table", { name: label }).querySelectorAll("tr")].map(
		(row) =>
			`${row.querySelector("th")?.textContent ?? ""}: ${row.querySelector("td")?.textContent ?? ""}`,
	);
}

function rateOf(canvas: StoryContext["canvas"], term: RegExp) {
	return canvas.getByText(term, { selector: "[data-rate]" }).parentElement;
}

/** Where a count's link opens, as the search params the Feedback table reads. */
function linkOf(canvas: StoryContext["canvas"], name: string) {
	const url = new URL(canvas.getByRole<HTMLAnchorElement>("link", { name }).href);
	// A list is a repeated key: one value reads as itself, several as the list.
	const search = Object.fromEntries(
		[...new Set(url.searchParams.keys())].map((key) => {
			const values = url.searchParams.getAll(key);
			return [key, values.length > 1 ? values : values[0]];
		}),
	);
	return { path: url.pathname, search };
}

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: DeliveryBreakdownCard,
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
		delivered: { status: "ready", counts: deliveredCounts, stale: false },
		withheld: { status: "ready", counts: withheldByReasonCounts, stale: false },
		failedDeliveries: { state: counted(1), list: FAILED_DELIVERIES, of: 15 },
	},
	argTypes: {
		overview: { control: false },
		delivered: { control: false },
		withheld: { control: false },
		failedDeliveries: { control: false },
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(rowsOf(canvas, "Delivered")).toEqual([
			"On GitHub: 8",
			"In conversation: 2",
			"On the practice page: 4",
			"Partly delivered: 1",
		]);
		await expect(rowsOf(canvas, "Withheld by reason")).toEqual([
			"The work moved on: 2",
			"Policy or settings: 1",
			"Rejected: 1",
		]);
		await expect(linkOf(canvas, "8, On GitHub")).toEqual({
			path: "/w/demo/admin/practices/reviews/feedback",
			search: {
				from: reviewOverviewScope.from,
				to: reviewOverviewScope.to,
				state: "DELIVERED",
				destination: "ON_WORK",
				tool: "GITHUB",
			},
		});
		await expect(linkOf(canvas, "1, Partly delivered").search).toEqual({
			from: reviewOverviewScope.from,
			to: reviewOverviewScope.to,
			partlyDelivered: "true",
		});
		await expect(linkOf(canvas, "2, The work moved on").search).toEqual({
			from: reviewOverviewScope.from,
			to: reviewOverviewScope.to,
			state: "WITHHELD",
			withheldFamily: "WORK_MOVED_ON",
		});
		await expect(linkOf(canvas, "1, Rejected").search.state).toBe("REJECTED");
		// The header counts complete delivery; the partial row has its own count.
		await expect(canvas.getByText("Delivered").nextElementSibling).toHaveTextContent("14");
		await expect(canvas.getByText("Withheld by reason").nextElementSibling).toHaveTextContent("4");
		// The whole row is the link: its words stretch over the row.
		await expect(canvas.getByRole("link", { name: "8, On GitHub" }).closest("tr")).toHaveClass(
			"relative",
		);
		await expect(rateOf(canvas, /^Feedback failed to deliver/u)).toHaveAttribute(
			"data-tone",
			"destructive",
		);
		await expect(linkOf(canvas, "1 of 15 sent").search.state).toBe("FAILED");
		await userEvent.click(
			canvas.getByRole("button", { name: "About delivered and withheld feedback" }),
		);
		await expect(
			await screen.findByRole("dialog", { name: "About delivered and withheld feedback" }),
		).toHaveTextContent(
			"Feedback failed to deliver is the share of the feedback sent that failed. It includes partly delivered feedback when another part failed. Above 5% it is red.",
		);
	},
});

/** 1 of 20 is 5%: at the mark, not past it, so grey. */
export const RateWithinThreshold = meta.story({
	args: { failedDeliveries: { state: counted(1), list: FAILED_DELIVERIES, of: 20 } },
	play: async ({ canvas }) => {
		await expect(rateOf(canvas, /^Feedback failed to deliver/u)).toHaveAttribute(
			"data-tone",
			"secondary",
		);
		canvas.getByText("5%");
	},
});

/** Withheld feedback whose reason is not recorded is a row, but no filter selects it alone. */
export const ReasonNotRecorded = meta.story({
	args: {
		withheld: {
			status: "ready",
			counts: [
				...withheldByReasonCounts,
				{ reason: "NOT_KNOWN_TO_THIS_BUILD", description: "A newer reason", count: 1 },
			],
			stale: false,
		},
	},
	play: async ({ canvas }) => {
		await expect(rowsOf(canvas, "Withheld by reason")).toContain("Reason not recorded: 1");
		await expect(canvas.queryByRole("link", { name: /Reason not recorded/u })).toBeNull();
	},
});

export const NothingYet = meta.story({
	args: {
		overview: readyReviewOverview({
			...practiceReviewOverview,
			feedback: { ...practiceReviewOverview.feedback, withheld: 0, rejected: 0 },
		}),
		delivered: { status: "ready", counts: { byDestination: [], partlyDelivered: 0 }, stale: false },
		withheld: { status: "ready", counts: [], stale: false },
		failedDeliveries: { state: counted(0), list: FAILED_DELIVERIES, of: 0 },
	},
	play: async ({ canvas }) => {
		canvas.getByText("Nothing delivered in the last 30 days");
		canvas.getByText("Nothing withheld in the last 30 days");
		// No count opens an empty list; only the title opens the Feedback tab, as on every card.
		await expect(canvas.getAllByRole("link").map((link) => link.textContent)).toStrictEqual([
			"Delivered and withheld",
		]);
	},
});

export const Loading = meta.story({
	args: {
		delivered: { status: "loading" },
		withheld: { status: "loading" },
		failedDeliveries: { state: { status: "loading" }, list: FAILED_DELIVERIES },
	},
	play: async ({ canvas }) => {
		await canvas.findByText("Loading delivered feedback by where it appeared…");
		await canvas.findByText("Loading withheld feedback by reason…");
		await canvas.findByText("Loading feedback that failed to deliver…");
	},
});

/** One split failed: it says so with its retry, and the other still answers. */
export const OneSplitFailed = meta.story({
	args: { withheld: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		canvas.getByText("We could not load withheld feedback by reason");
		await expect(rowsOf(canvas, "Delivered")).toHaveLength(4);
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

/** Delivery details wait for the selected range's reads. */
export const Stale = meta.story({
	args: {
		delivered: { status: "ready", counts: deliveredCounts, stale: true },
		failedDeliveries: { state: counted(1, true), list: FAILED_DELIVERIES, of: 15 },
	},
	play: async ({ canvas }) => {
		await canvas.findByText("Loading delivered feedback by where it appeared…");
		await expect(canvas.queryByRole("table", { name: "Delivered" })).toBeNull();
		await expect(rateOf(canvas, /^Feedback failed to deliver/u)).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

/** Fresh breakdowns wait while the overview still shows the previous range. */
export const RangeUpdating = meta.story({
	args: { overview: { status: "ready", overview: practiceReviewOverview, stale: true } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading withheld feedback by reason…");
		await canvas.findByText("Loading delivered feedback by where it appeared…");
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
		await expect(canvas.getByRole("link", { name: "8, On GitHub" })).toBeVisible();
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

/** The range holds feedback from fewer than five reviews: neither split is drawn. */
export const WithheldFeedback = meta.story({
	args: {
		overview: readyReviewOverview({ ...practiceReviewOverview, feedback: null }),
		failedDeliveries: {
			state: { status: "ready", total: null, stale: false },
			list: FAILED_DELIVERIES,
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("The feedback breakdown is not shown for this range.");
		await expect(canvas.queryByRole("table")).not.toBeInTheDocument();
		await expect(rateOf(canvas, /^Feedback failed to deliver/u)).toHaveTextContent("Not shown");
	},
});

/** One count of a shown split is withheld: its row says so, and the total is a lower bound. */
export const WithheldCount = meta.story({
	args: {
		overview: readyReviewOverview({
			...practiceReviewOverview,
			feedback: { ...practiceReviewOverview.feedback, rejected: null },
		}),
	},
	play: async ({ canvas }) => {
		await expect(rowsOf(canvas, "Withheld by reason")).toContain("Rejected: Not shown");
		canvas.getByText(/^At least \d+$/u);
	},
});

/** The overview withholds the count even when the reasons read has numbers. */
export const WithheldReasonCounts = meta.story({
	args: {
		overview: readyReviewOverview({
			...practiceReviewOverview,
			feedback: { ...practiceReviewOverview.feedback, withheld: null },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Withheld by reason").nextElementSibling).toHaveTextContent(
			"Not shown",
		);
		await expect(canvas.queryByRole("table", { name: "Withheld by reason" })).toBeNull();
		await expect(canvas.getByRole("table", { name: "Delivered" })).toBeVisible();
	},
});

/** The overview withholds delivery even when a destination has a count. */
export const WithheldDeliveredCounts = meta.story({
	args: {
		overview: readyReviewOverview({
			...practiceReviewOverview,
			feedback: { ...practiceReviewOverview.feedback, ready: 5, delivered: null },
		}),
		delivered: {
			status: "ready",
			counts: {
				byDestination: [{ destination: "ON_WORK", tool: "GITHUB", count: 1 }],
				partlyDelivered: 0,
			},
			stale: false,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Delivered").nextElementSibling).toHaveTextContent("Not shown");
		await expect(canvas.queryByRole("table", { name: "Delivered" })).toBeNull();
		await expect(canvas.getByRole("table", { name: "Withheld by reason" })).toBeVisible();
	},
});
