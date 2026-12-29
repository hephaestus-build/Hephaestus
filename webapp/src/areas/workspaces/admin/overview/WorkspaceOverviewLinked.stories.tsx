import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkspaceSetupSummary } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary";
import { CompletedOverview } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary.stories";
import { withStandardPage } from "@/stories/decorators";
import { LinkedPages } from "@/stories/LinkedOverview";
import { daysBefore } from "@/stories/story-clock";
import { healthy } from "./overview-fixtures";

const { state: setup } = CompletedOverview.composed.args;
const awaitingFirstReview =
	setup.status === "ready"
		? { ...setup, facts: { ...setup.facts, firstReview: { status: "none" as const } } }
		: setup;

const stoppedReviews = {
	state: {
		status: "ready" as const,
		overview: {
			...healthy,
			reviews: { ...healthy.reviews, faults: ["QUEUE_STALLED" as const] },
		},
	},
};

const meta = preview.meta({
	component: LinkedPages,
	decorators: [withStandardPage],
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [390, 1440] },
		docs: {
			description: {
				component:
					"Which practices the work does not meet, and whether those results can be trusted. A card or one of its bars opens the page with every measure day by day.",
			},
		},
	},
	args: { workspace: "normal" },
});

/** Thirty days of a team. All practices stand in the workspace's order, also one without results. */
export const Normal = meta.story({
	play: async ({ canvas }) => {
		const practices = canvas.getByRole("list", { name: "Practices" });
		await expect(practices.children).toHaveLength(8);
		await expect(practices.lastElementChild).toHaveTextContent("No results");
		await expect(canvas.getByRole("list", { name: "Mentoring in numbers" })).toHaveTextContent(
			"2 runs timed out",
		);
	},
});

/** Reviews wait and none finishes. The two hours say so, and the details open by themselves. */
export const Stalled = meta.story({
	args: { workspace: "stalled", status: stoppedReviews },
	play: async ({ canvas }) => {
		const line = canvas.getByRole("button", { name: /No reviews are finishing/u });
		await expect(line).toHaveAttribute("aria-expanded", "true");
		await expect(line).toHaveTextContent("0 finished");
		await expect(canvas.queryByText(/Reviews are queued/u)).not.toBeInTheDocument();
	},
});

/** The same long queue, but forty reviews finished while three arrived. It asks for nothing. */
export const Recovering = meta.story({
	args: { workspace: "recovering" },
	play: async ({ canvas }) => {
		const line = canvas.getByRole("button", { name: /Reviews are catching up/u });
		await expect(line).toHaveAttribute("aria-expanded", "false");
		await expect(line).toHaveTextContent("3 requested");
		await expect(line).toHaveTextContent("40 finished");
	},
});

/** Many results of one practice are marked incorrect, so its criteria come before all numbers. */
export const WrongCriteria = meta.story({
	args: { workspace: "criteria" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Check the criteria of/u)).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Open marked results" })).toBeVisible();
	},
});

/** Week 10 of a course: 24 practices and thousands of results. */
export const CourseWeek10 = meta.story({ args: { workspace: "course" } });

/** The first review runs. Setup leads, and the practices wait for their first result. */
export const FirstDay = meta.story({
	args: {
		workspace: "first",
		initialRange: "7d",
		status: {
			state: { status: "ready", overview: { ...healthy, firstReviewAvailable: false } },
			setupComplete: false,
			setupDetails: (
				<WorkspaceSetupSummary {...CompletedOverview.composed.args} state={awaitingFirstReview} />
			),
		},
	},
});

/** Three reviews in a month. The counts stay counts, and the bars stay short. */
export const Quiet = meta.story({ args: { workspace: "quiet" } });

/** On a phone, each practice has its name over its bar. */
export const Phone = meta.story({
	args: { workspace: "normal" },
	globals: { viewport: { value: "phone390" } },
});

/** Reviews still run, and no comment has reached GitHub for three days. */
export const FeedbackMissing = meta.story({
	args: {
		workspace: "broken",
		status: {
			state: {
				status: "ready",
				overview: {
					...healthy,
					commentDelivery: { failed: true, unconfirmed: false },
					integrations: {
						connected: ["GITHUB", "SLACK"],
						faults: [
							{
								tool: "GITHUB",
								cause: "CREDENTIAL_REFUSED",
								action: "RECONNECT",
								openedAt: daysBefore(2),
							},
						],
					},
				},
			},
		},
	},
});

/** Documents, threads and boards, without a repository. */
export const WithoutCode = meta.story({ args: { workspace: "documents" } });

/** The way there and back: a card opens the page, and the link above its title returns. */
export const CardOpensActivity = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("link", { name: "Mentoring" }));
		await expect(canvas.getByRole("heading", { name: "Day by day" })).toBeVisible();
		await waitFor(async () => expect(window.scrollY).toBeGreaterThan(0));
		await userEvent.click(canvas.getByRole("link", { name: "Back to Overview" }));
		await expect(canvas.getByRole("heading", { name: "Results by practice" })).toBeVisible();
	},
});

/** The page that every card opens: all measures on one axis, each with all its parts. */
export const Activity = meta.story({
	args: { page: "activity" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Highlights" })).toHaveTextContent(
			"“Errors carry their context” accounts for 19 of 35 results marked “Not met”.",
		);
		await expect(canvas.getByRole("link", { name: "Open results" })).toBeVisible();
	},
});

export const ActivityYear = meta.story({
	args: { page: "activity", initialRange: "1y" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Month by month" })).toBeVisible();
		canvas.getByRole("slider", { name: "Month" });
	},
});

/** The arrow keys select a day. Its figures replace those of the period, and its reviews open below. */
export const ActivityDay = meta.story({
	args: { page: "activity" },
	play: async ({ canvas, userEvent }) => {
		const day = canvas.getByRole("slider", { name: "Day" });
		day.focus();
		await userEvent.keyboard("{ArrowLeft}{ArrowLeft}{ArrowLeft}");
		await expect(day).toHaveValue("26");
		const work = canvas.getByRole("region", { name: /^Reviews, /u });
		await expect(work).toBeVisible();
		const end = canvas.getByRole("slider", { name: "End of the selected period" });
		end.focus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(end).toHaveValue("27");
		await userEvent.click(canvas.getByRole("button", { name: "Later" }));
		await expect(canvas.getByRole("slider", { name: "Day" })).toHaveValue("28");
		await userEvent.click(canvas.getByRole("button", { name: "Clear selection" }));
		await expect(canvas.queryByRole("region", { name: /^Reviews, /u })).toBeNull();
	},
});

/** Today is a day on the week's axis. */
export const ActivityToday = meta.story({
	args: { page: "activity", initialRange: "today", initialSelection: { from: 6, to: 6 } },
});

/** Three reviews in a month are named, because a count of three says less than their titles. */
export const ActivityQuiet = meta.story({ args: { page: "activity", workspace: "quiet" } });

/** About a thousand reviews on a weekday. */
export const ActivityBusy = meta.story({ args: { page: "activity", workspace: "busy" } });

const failed = { status: "error" as const, error: { status: 503 }, onRetry: fn(), pending: false };

/** The control for the range stays while the figures load. */
export const ActivityLoading = meta.story({ args: { reads: () => ({ status: "loading" }) } });

export const ActivityFailed = meta.story({ args: { reads: () => failed } });

/** The results and reviews still count when mentoring cannot be read and AI usage is on its way. */
export const OtherReadsMissing = meta.story({
	args: {
		reads: ({ period, ...view }) => ({
			status: "ready",
			...view,
			period: { overview: period.overview },
			mentoring: failed,
			usage: { status: "loading" },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load mentoring")).toBeVisible();
		await expect(canvas.getByRole("status", { name: "Loading AI usage…" })).toBeVisible();
		await expect(canvas.getByRole("heading", { name: "Reviews" })).toBeVisible();
		await expect(canvas.queryByText(/mentoring runs/u)).toBeNull();
	},
});

/** A missing time does not hide the rest of the activity. */
export const ActivityDetailsUnavailable = meta.story({
	args: {
		page: "activity",
		reads: ({ period, ...view }) => ({
			status: "ready",
			...view,
			period: { ...period, timing: undefined },
			details: { "review timing": failed },
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load review timing")).toBeVisible();
	},
});

/** The page behind the cards leaves out the lanes that it cannot read, and says so. */
export const ActivityWithoutMentoring = meta.story({
	args: {
		page: "activity",
		reads: ({ period: { activity: _, ...period }, ...view }) => ({
			status: "ready",
			...view,
			period,
			mentoring: failed,
		}),
	},
});

/** No reviews, runs or calls in the period. */
export const ActivityEmpty = meta.story({
	args: {
		page: "activity",
		reads: ({ period, ...view }) => ({
			status: "ready",
			...view,
			period: {
				overview: {
					...period.overview,
					buckets: period.overview.buckets.map(({ start }) => ({
						start,
						reviews: 0,
						results: 0,
						feedback: 0,
						breakdown: null,
					})),
				},
				activity: period.activity && { ...period.activity, days: [] },
				usage: period.usage && { ...period.usage, models: [] },
			},
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No activity in the last 30 days.")).toBeVisible();
	},
});
