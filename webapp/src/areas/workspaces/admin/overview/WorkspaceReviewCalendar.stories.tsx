import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import { readyReviewOverview } from "@/areas/reviews/admin/practice-reviews/fixtures";

import { activityPeriod } from "./overview-activity-fixtures";
import { WorkspaceReviewCalendar } from "./WorkspaceReviewCalendar";

const period = activityPeriod("busy", "30d");
const meta = preview.meta({
	component: WorkspaceReviewCalendar,
	decorators: [withStandardPage],
	args: {
		state: { status: "loading" },
		previous: { status: "none" },
		previousName: "the previous 30 days",
		scope: period.scope,
		workspaceSlug: "acme",
	},
});

export const Loading = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status", { name: "Loading activity" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

/** Each outcome links to the rows it counts. A correction does not change the stored outcome. */
export const ReviewOutcomes = meta.story({
	args: { state: readyReviewOverview({ ...period.overview, resultsMarkedIncorrect: 1 }) },
	play: async ({ canvas }) => {
		for (const word of ["waiting", "running", "completed", "partial", "failed", "cancelled"]) {
			await expect(
				canvas.getByRole("link", { name: new RegExp(String.raw`^\d+ ${word}$`, "u") }),
			).toHaveAttribute("href", expect.stringContaining("status="));
		}
		await expect(canvas.getByRole("link", { name: /^\d+ could not determine$/u })).toHaveAttribute(
			"href",
			expect.stringContaining("COULD_NOT_DETERMINE"),
		);
	},
});
export const GitLab = meta.story({
	args: { state: readyReviewOverview(period.overview), provider: "GITLAB" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "27 merge requests" })).toHaveAttribute(
			"href",
			expect.stringContaining("itemKind=scm.pull_request"),
		);
	},
});

/** Each bar opens its UTC day. The period heading keeps its own link. */
export const DailyBreakdown = meta.story({
	args: { state: readyReviewOverview(period.overview), scope: period.scope },
	play: async ({ canvas, userEvent }) => {
		const dated = canvas.getAllByRole<HTMLAnchorElement>("link", {
			name: /^Reviews · .*completed.*requests?/u,
		});
		const day = dated[0];
		if (!day) {
			throw new Error("Missing completed review");
		}
		await userEvent.hover(day);
		await expect(canvas.getByText(/^Reviews · /u)).toBeVisible();
		const params = new URL(day.href).searchParams;
		await expect(params.get("from")).toBe(params.get("to"));
		await expect(params.get("utcDates")).toBe("true");
		await userEvent.unhover(day);
	},
});
