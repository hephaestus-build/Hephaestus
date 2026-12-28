import { expect, fireEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import { practiceReviewOverview, readyReviewOverview, reviewOverviewScope } from "./fixtures";
import { WorkspaceReviewCalendar } from "./WorkspaceReviewCalendar";

const meta = preview.meta({
	component: WorkspaceReviewCalendar,
	decorators: [withStandardPage],
	args: {
		state: { status: "loading" },
		previous: { status: "none" },
		previousName: "the previous 30 days",
		scope: reviewOverviewScope,
		workspaceSlug: "acme",
	},
});

export const Loading = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Review activity by date" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const SharedDate = meta.story({
	args: { state: readyReviewOverview() },
	play: async ({ canvas }) => {
		const results = canvas.getByRole("slider", { name: "Date for results" });
		await fireEvent.keyDown(results, { key: "Home" });
		for (const slider of canvas.getAllByRole("slider")) {
			await expect(slider).toHaveValue("0");
		}
		await expect(
			canvas.getByRole("combobox", { name: "Date in review activity" }),
		).toHaveTextContent(utcBucketLabel(practiceReviewOverview.from, "DAY"));
		await expect(
			canvas.getByRole("link", { name: /^\d+ results? for the selected date$/u }),
		).toHaveAttribute("href", expect.stringContaining("utcDates=true"));
	},
});

export const GitLab = meta.story({
	args: { state: readyReviewOverview(), provider: "GITLAB" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "39 merge requests" })).toHaveAttribute(
			"href",
			expect.stringContaining("itemKind=scm.pull_request"),
		);
	},
});

/** The mentoring section links to feedback for the same selected UTC day as Reviews. */
export const Mentoring = meta.story({
	args: { state: readyReviewOverview(), stages: ["feedback"] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Date in feedback" })).toBeVisible();
		await expect(canvas.queryByRole("list", { name: "Results by outcome" })).toBeNull();
	},
});
