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

export const CalendarFailed = meta.story({
	args: {
		overview: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load review activity")).toBeVisible();
		await expect(canvas.getByRole("region", { name: "The queue" })).toBeVisible();
	},
});
