import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { quietPracticeReviewOverview } from "@/areas/reviews/admin/practice-reviews/fixtures";
import { withStandardPage } from "@/stories/decorators";
import { activityPeriod } from "./overview-activity-fixtures";
import { Empty as EmptyUsage } from "./WorkspaceResources.stories";
import { WorkspaceReviewActivity } from "./WorkspaceReviewActivity";

const period = activityPeriod("busy", "30d");
const previous = activityPeriod("busy", "30d", true);
const meta = preview.meta({
	component: WorkspaceReviewActivity,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "acme",
		problems: period.problems,
		range: "30d",
		onRangeChange: fn(),
		scope: period.scope,
		overview: { status: "ready", overview: period.overview, stale: false },
		previous: { status: "ready", period: { overview: previous.overview } },
		previousActivity: previous.activity,
		previousUsage: previous.usage,
		locations: period.locations,
		withheldLocations: period.withheldLocations,
		usage: { status: "ready", usage: period.usage },
		mentoring: { status: "ready", activity: period.activity },
		timing: { status: "ready", timing: period.timing, stale: false },
	},
});

/** Status and destination links carry the same period. Inspecting a day never changes them. */
export const InspectActivity = meta.story({
	play: async ({ canvas, userEvent }) => {
		const results = canvas.getByRole("link", { name: "Results" });
		const href = results.getAttribute("href");
		await expect(href).toMatch(/utcDates=true/u);
		await expect(href).toMatch(/liveOnly=true/u);
		const dates = canvas.getAllByRole<HTMLAnchorElement>("link", { name: /^Results ·/u });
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
		const unmet = canvas.getByRole<HTMLAnchorElement>("link", { name: "26 not met" });
		const filters = new URL(unmet.href).searchParams;
		await expect(filters.has("practiceSlug")).toBe(false);
		await expect(filters.get("outcome")).toContain("NOT_MET");
	},
});
/** A successful read with no activity is distinct from a missing response. */
export const Empty = meta.story({
	args: {
		overview: { status: "ready", overview: quietPracticeReviewOverview, stale: false },
		mentoring: {
			status: "ready",
			activity: {
				asOf: period.overview.to,
				days: [],
				active: [],
				turns: 0,
				knownParticipants: 0,
				calibration: [],
				testDays: [],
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
				...period.overview,
				failedReviews: { EXECUTION_FAILED: 2 },
				withheldFeedback: { NOTHING_NEW: 1, COMPOSER_WITHHELD: 1 },
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		const held = canvas.getByRole("link", { name: /^\d+ withheld$/u });
		await userEvent.hover(held);
		await expect(await screen.findByText(/There was nothing new to send/u)).toBeVisible();
		await expect(screen.getByText(/The draft left this feedback out/u)).toBeVisible();
		await userEvent.unhover(held);
	},
});
export const Loading = meta.story({
	args: { overview: { status: "loading" }, timing: { status: "loading" } },
});

/** Document reviews produce results without sending feedback. The calendar omits delivery figures. */
export const DocumentsOnly = meta.story({
	args: {
		feedbackSupported: false,
		mentoring: {
			status: "ready",
			activity: {
				...period.activity,
				days: period.activity.days.filter((d) => d.operation !== "FEEDBACK"),
			},
		},
		timing: {
			status: "ready",
			stale: false,
			timing: {
				...period.timing,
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
		await expect(canvas.getByRole("list", { name: "Mentoring outcomes" })).toBeVisible();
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
		timing: {
			status: "ready",
			timing: {
				...period.timing,
				queue: { count: 0, medianSeconds: null, p90Seconds: null },
				model: { count: 0, medianSeconds: null, p90Seconds: null },
			},
			stale: false,
		},
		mentoring: {
			status: "ready",
			activity: {
				...period.activity,
				calibration: [],
				testDays: [],
				days: period.activity.days.filter((d) => d.operation === "TURN"),
			},
		},
		usage: EmptyUsage.composed.args.usage,
		scope: { liveOnly: true },
		overview: {
			status: "ready",
			stale: false,
			overview: { ...quietPracticeReviewOverview, from: period.overview.to, buckets: [] },
		},
	},
	play: async ({ canvas, userEvent }) => {
		const turn = canvas.getByRole("slider", { name: "Date for mentoring" });
		turn.focus();
		await userEvent.keyboard("{Home}");
		await expect(turn).toHaveValue("0");
		await expect(canvas.queryByRole("heading", { name: "Reviews" })).toBeNull();
	},
});
