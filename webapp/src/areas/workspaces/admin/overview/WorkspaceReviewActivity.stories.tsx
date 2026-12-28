import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { Measured, Empty as EmptyUsage } from "./WorkspaceResources.stories";

import { withStandardPage } from "@/stories/decorators";

import {
	deliveredByLocationCounts,
	practiceReviewOverview,
	quietPracticeReviewOverview,
	practiceReviewTiming,
	reviewOverviewScope,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { WorkspaceReviewActivity } from "./WorkspaceReviewActivity";

const meta = preview.meta({
	component: WorkspaceReviewActivity,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "acme",
		range: "30d",
		onRangeChange: fn(),
		scope: { ...reviewOverviewScope, utcDates: true, liveOnly: true },
		overview: { status: "ready", overview: practiceReviewOverview, stale: false },
		previous: { status: "none" },
		locations: { status: "ready", counts: deliveredByLocationCounts },
		usage: Measured.composed.args.usage,
		mentoring: {
			status: "ready",
			activity: {
				asOf: practiceReviewOverview.to,
				active: [],
				turns: 21,
				knownParticipants: 6,
				days: [
					{
						day: practiceReviewOverview.from,
						operation: "TURN",
						state: "ENDED",
						outcome: "COMPLETED",
						amount: 21,
						elapsed: 132,
						waiting: 10,
						response: 142,
						retried: 0,
					},
				],
			},
		},
		timing: { status: "ready", timing: practiceReviewTiming, stale: false },
	},
});

/** Status and destination links carry the same period. Inspecting a day never changes them. */
export const InspectActivity = meta.story({
	play: async ({ canvas, userEvent }) => {
		const results = canvas.getByRole("link", { name: "Practice results" });
		const href = results.getAttribute("href");
		await expect(href).toMatch(/utcDates=true/u);
		await expect(href).toMatch(/liveOnly=true/u);
		const dates = canvas.getAllByRole<HTMLAnchorElement>("link", { name: /^Practice results ·/u });
		dates[0]?.focus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(dates[1]).toHaveFocus();
		const target = dates[1];
		if (!target) {
			throw new Error("Missing date link");
		}
		const day = new URL(target.href).searchParams;
		await expect(day.get("from")).toBe(day.get("to"));
		await expect(day.get("liveOnly")).toBe("true");
		await expect(results).toHaveAttribute("href", href);
		await userEvent.tab();
		const practices = canvas.getByRole("button", { name: /^\d+ practices$/u });
		await userEvent.click(practices);
		const dialog = await screen.findByRole("dialog");
		const link = dialog.querySelector("a");
		await expect(link).toHaveAttribute("href", expect.stringContaining("practiceSlug="));
		await userEvent.keyboard("{Escape}");
	},
});
/** A successful read with no activity is distinct from a missing response. */
export const Empty = meta.story({
	args: {
		overview: { status: "ready", overview: quietPracticeReviewOverview, stale: false },
		mentoring: {
			status: "ready",
			activity: {
				asOf: practiceReviewOverview.to,
				days: [],
				active: [],
				turns: 0,
				knownParticipants: 0,
			},
		},
		usage: EmptyUsage.composed.args.usage,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No activity in the last 30 days.")).toBeVisible();
	},
});
/** Read the recorded cause for the same window as the feedback figures. */
export const StopReasons = meta.story({
	args: {
		overview: {
			status: "ready",
			stale: false,
			overview: {
				...practiceReviewOverview,
				failedReviews: { EXECUTION_FAILED: 3 },
				withheldFeedback: { NOTHING_NEW: 2, COMPOSER_WITHHELD: 1, REJECTED: 1 },
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Why feedback was withheld" }));
		await expect(await screen.findByText("There was nothing new to send.")).toBeVisible();
		await expect(screen.getByText("The draft left this feedback out.")).toBeVisible();
	},
});
export const Loading = meta.story({
	args: { overview: { status: "loading" }, timing: { status: "loading" } },
});

/** Document reviews produce results without sending feedback. The calendar omits delivery figures. */
export const DocumentsOnly = meta.story({
	args: {
		feedbackSupported: false,
		timing: {
			status: "ready",
			stale: false,
			timing: {
				...practiceReviewTiming,
				total: { count: 0, medianSeconds: null, p90Seconds: null },
				totalShares: null,
				totalSharesUnavailable: "NO_MEASURED_TIME",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Review time" })).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Results by outcome" })).toBeVisible();
		await expect(canvas.queryByText(/No measured time to a comment/u)).toBeNull();
		await expect(canvas.queryByRole("list", { name: "Feedback by delivery" })).toBeNull();
		await expect(canvas.queryByRole("columnheader", { name: "Feedback delivered" })).toBeNull();
	},
});

export const CalendarFailed = meta.story({
	args: {
		overview: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load review activity")).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Turn outcomes" })).toBeVisible();
		await expect(canvas.getByRole("region", { name: "AI spend" })).toBeVisible();
	},
});

/** The period totals remain visible while the destination counts load. */
export const LoadingDestinations = meta.story({ args: { locations: { status: "loading" } } });
export const DestinationsUnavailable = meta.story({
	args: {
		locations: { status: "error", error: new Error("Unavailable"), onRetry: fn(), pending: false },
	},
});

/** All time starts with real activity even when the workspace has never reviewed work. */
export const BeforeFirstReview = meta.story({
	args: {
		range: "all",
		scope: { liveOnly: true },
		overview: {
			status: "ready",
			stale: false,
			overview: { ...quietPracticeReviewOverview, from: practiceReviewOverview.to, buckets: [] },
		},
	},
	play: async ({ canvas, userEvent }) => {
		const turn = canvas.getByRole("slider", { name: "Date for mentoring turns" });
		turn.focus();
		await userEvent.keyboard("{Home}");
		await expect(turn).toHaveValue("0");
		await expect(canvas.queryByRole("heading", { name: "Reviews" })).toBeNull();
	},
});
