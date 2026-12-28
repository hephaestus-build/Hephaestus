import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";

import {
	readyReviewOverview,
	quietPracticeReviewOverview,
} from "@/areas/reviews/admin/practice-reviews/fixtures";

import { activityPeriod } from "@/stories/overview-activity-fixtures";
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
	play: async ({ canvas, canvasElement }) => {
		const charts = canvasElement.querySelectorAll('[data-slot="chart"]');
		for (const [index, key] of (["reviews", "results", "feedback"] as const).entries()) {
			const chart = charts[index];
			if (!chart) {
				throw new Error("Missing activity chart");
			}
			const tracks = chart.querySelectorAll('[data-slot="bucket-track"]');
			const counts = new Map<string, number>();
			for (const [i, bucket] of period.overview.buckets.entries()) {
				const total = bucket[key] ?? 0;
				const pieces = tracks[i]?.querySelectorAll<HTMLElement>('[data-slot="bar-segment"]') ?? [];
				let shown = 0;
				for (const piece of pieces) {
					const code = piece.dataset.outcome ?? "";
					const value = (Number.parseFloat(piece.style.getPropertyValue("--share")) * total) / 100;
					counts.set(code, (counts.get(code) ?? 0) + value);
					shown += value;
				}
				await expect(shown).toBeCloseTo(total);
			}
			if (key === "results") {
				await expect(counts.get("met")).toBeCloseTo(period.overview.results?.met ?? 0);
				await expect(counts.get("notMet")).toBeCloseTo(period.overview.results?.notMet ?? 0);
				await expect(chart.querySelector('[data-outcome="met"]')).toHaveClass("text-success");
				await expect(chart.querySelector('[data-outcome="notMet"]')).toHaveClass("text-warning");
			}
		}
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

/** A comparison runs each version separately. Its saved case is counted once. */
export const Calibration = meta.story({
	args: {
		state: readyReviewOverview(quietPracticeReviewOverview),
		activity: {
			...period.activity,
			turns: 0,
			knownParticipants: 0,
			days: [],
			testDays: [
				{
					day: period.overview.from,
					amount: 3,
					queued: 0,
					running: 1,
					complete: 1,
					cancelled: 0,
					partial: 0,
					failed: 1,
				},
			],
			calibration: {
				practices: 2,
				versions: 3,
				savedCases: 1,
				comparisons: 1,
				running: 1,
				queued: 0,
				complete: 1,
				cancelled: 0,
				failed: 1,
				partial: 0,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 saved case")).toBeVisible();
		await expect(canvas.getByText("1 version comparison")).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Calibration tests" })).toBeVisible();
		await expect(canvas.getByRole("slider", { name: "Date for calibration tests" })).toHaveValue(
			"29",
		);
		await expect(canvas.getByText("3 versions tested")).toBeVisible();
		await expect(canvas.getByText("1 failed")).toBeVisible();
		await expect(canvas.getByText("2 practices")).toBeVisible();
	},
});
