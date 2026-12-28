import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import { withStandardPage } from "@/stories/decorators";

import {
	idleReviewQueue,
	practiceReviewOverview,
	practiceReviewTiming,
	reviewOverviewScope,
	workspacePractices,
} from "./fixtures";
import { WorkspaceReviewActivity } from "./WorkspaceReviewActivity";

const meta = preview.meta({
	component: WorkspaceReviewActivity,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "acme",
		range: "30d",
		onRangeChange: fn(),
		scope: reviewOverviewScope,
		overview: { status: "ready", overview: practiceReviewOverview, stale: false },
		previous: { status: "none" },
		queue: { status: "ready", queue: idleReviewQueue },
		timing: { status: "ready", timing: practiceReviewTiming, stale: false },
		practices: workspacePractices,
	},
});

/** The queue shows current work. The chosen period covers timing, the calendar and practice results. Select a day to open the corresponding lists. */
export const SelectDate = meta.story({
	play: async ({ canvas, userEvent }) => {
		const date = canvas.getByRole("combobox", { name: "Date in review activity" });
		await userEvent.click(date);
		await userEvent.click(
			await screen.findByRole("option", {
				name: utcBucketLabel(practiceReviewOverview.from, "DAY"),
			}),
		);
		await expect(
			canvas
				.getByRole("link", { name: /^\d+ reviews? for the selected date$/u })
				.getAttribute("href"),
		).toMatch(/utcDates=true/u);
	},
});

export const Loading = meta.story({
	args: { overview: { status: "loading" }, timing: { status: "loading" } },
});

export const SidebarAt1280 = meta.story({
	// The report has 1,280 px minus the expanded sidebar and the page insets.
	decorators: [
		(Story) => (
			<div className="w-full max-w-[920px]">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		const name = canvas.getByRole("link", { name: "Thin controllers" });
		await expect(name.getBoundingClientRect().width).toBeGreaterThan(90);
		await expect(canvas.getByRole("columnheader", { name: "Met" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "All practice figures" })).toHaveAttribute(
			"href",
			"/w/acme/admin/practices/reviews/overview?range=30d#practice-review-counts",
		);
	},
});

/** Document reviews produce results without sending feedback. The calendar and practice table omit delivery figures. */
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
		await expect(canvas.getByRole("region", { name: "The queue" })).toBeVisible();
	},
});
