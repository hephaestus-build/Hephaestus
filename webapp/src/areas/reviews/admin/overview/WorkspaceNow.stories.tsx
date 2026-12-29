import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { expectSettledVisible } from "@/stories/overlay";

import {
	busyReviewQueue,
	idleReviewQueue,
	reviewQueueHead,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { loads } from "./review-flow-fixtures";
import { WorkspaceNow } from "./WorkspaceNow";

const { asOf } = busyReviewQueue;

const meta = preview.meta({
	component: WorkspaceNow,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "orbit",
		queue: { status: "ready", queue: loads.idle },
		mentoring: {
			status: "ready",
			activity: {
				asOf,
				active: [],
				turns: 0,
				knownParticipants: 0,
				testDays: [],
				days: [],
			},
		},
		comparisons: { status: "ready", comparisons: [] },
	},
});
/** All three reads must succeed before the workspace can appear idle. */
export const Idle = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No reviews running or queued")).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
		await expect(canvas.queryByText("Last 6 hours")).toBeNull();
	},
});
export const RecentlyFinished = meta.story({
	args: { queue: { status: "ready", queue: loads.recent } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Last review finished between/u)).toBeVisible();
		await expect(canvas.getByText("Last 6 hours")).toBeVisible();
	},
});
/** A live review, mentoring support and a test of a saved case. */
export const InProgress = meta.story({
	args: {
		queue: { status: "ready", queue: loads.mixed },
		mentoring: {
			status: "ready",
			activity: {
				asOf,
				turns: 1,
				knownParticipants: 1,
				testDays: [],
				days: [
					{
						day: new Date(`${asOf.toISOString().slice(0, 10)}T00:00:00Z`),
						amount: 1,
						operation: "TURN",
						state: "LEASED",
						retried: 0,
					},
				],
				active: [
					{
						attempt: 1,
						participant: "Lee Park",
						models: "GPT-5.4 mini",
						tokens: 1467,
						cost: 0.005,
						state: "LEASED",
						operation: "TURN",
						since: new Date(asOf.getTime() - 34_000),
					},
				],
			},
		},
		comparisons: {
			status: "ready",
			comparisons: [
				{
					comparisonId: "saved",
					startedAt: new Date(asOf.getTime() - 81_000),
					running: true,
					tests: [
						{
							startedAt: new Date(asOf.getTime() - 81_000),
							state: "COMPLETE",
							models: "GPT-5.4",
							tokens: 3491,
						},
						{
							startedAt: new Date(asOf.getTime() - 81_000),
							state: "RUNNING",
							attempt: 1,
							models: "GPT-5.4 mini",
						},
					],
				},
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Lee Park")).toBeVisible();
		await expect(canvas.getByText("Calibration, 1 of 2")).toBeVisible();
		await expect(canvas.getByText("GPT-5.4 vs. GPT-5.4 mini")).toBeVisible();
		const mentoring = canvas.getByRole("button", { name: "1 mentoring run" });
		await userEvent.click(mentoring);
		const runs = within(await screen.findByRole("dialog", { name: "Mentoring runs" }));
		await expect(runs.getByText("Lee Park")).toBeVisible();
		await expect(runs.getByText("GPT-5.4 mini")).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(mentoring).toHaveFocus());
		await userEvent.click(canvas.getByRole("button", { name: "1 Calibration test" }));
		const tests = within(await screen.findByRole("dialog", { name: "Calibration tests" }));
		await expect(tests.getAllByRole("listitem")).toHaveLength(2);
		await expect(tests.getByText("Completed")).toBeVisible();
		await expect(tests.getByText("Running")).toBeVisible();
		await userEvent.keyboard("{Escape}");
	},
});
/** The summary stays short. Open Mentoring to inspect every run, including ones with no measured cost. */
export const BusyMentoring = meta.story({
	args: {
		mentoring: {
			status: "ready",
			activity: {
				asOf,
				turns: 4,
				knownParticipants: 4,
				days: [],
				testDays: [],
				active: ["Ari Diaz", "Sam Lee", undefined, "Jo Chen", "Robin Brown"].map(
					(participant, i) => ({
						participant,
						operation: participant == null ? "FEEDBACK" : "TURN",
						state: i < 2 ? "LEASED" : "QUEUED",
						attempt: 1,
						since: new Date(asOf.getTime() - (5 - i) * 47_000),
					}),
				),
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByText("Mentoring · Waiting")).toHaveLength(3);
		await userEvent.click(canvas.getByRole("button", { name: "5 mentoring runs" }));
		const runs = within(await screen.findByRole("dialog", { name: "Mentoring runs" }));
		await expect(runs.getAllByRole("listitem")).toHaveLength(5);
		await expect(runs.getByText("After a review")).toBeVisible();
		await expect(runs.getByText("Robin Brown")).toBeVisible();
		await expect(runs.queryByText(/\$0/u)).toBeNull();
		await userEvent.keyboard("{Escape}");
	},
});
/** Up to five active runs show elapsed time and the usual duration for their stage. */
export const KeepingUp = meta.story({
	args: { queue: { status: "ready", queue: loads.healthy } },
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("list", { name: "Work queue" })).getAllByRole("listitem"),
		).toHaveLength(5);
		await expect(canvas.getByRole("link", { name: "4 reviews" })).toHaveAttribute(
			"href",
			expect.stringContaining("queueState=RUNNING"),
		);
	},
});
/** A short wave with more reviews finishing than arriving. */
export const BusyQueue = meta.story({ args: { queue: { status: "ready", queue: loads.wave } } });
export const Stalled = meta.story({
	args: { queue: { status: "ready", queue: loads.stalled } },
	play: async ({ canvas }) => {
		const rows = within(canvas.getByRole("list", { name: "Work queue" })).getAllByRole("listitem");
		await expect(rows).toHaveLength(5);
		await expect(rows[0]).toHaveTextContent("#1436");
		await expect(rows[3]).toHaveTextContent("Waiting");
		await expect(rows[4]).toHaveTextContent("Reviewing");
		await expect(canvas.getByRole("link", { name: "168 waiting" })).toHaveAttribute(
			"href",
			expect.stringContaining("queueState=WAITING"),
		);
	},
});
export const ManyRunning = meta.story({
	args: { queue: { status: "ready", queue: loads.parallel } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("60 reviews")).toBeVisible();
		const stages = within(canvas.getByRole("list", { name: "Review stages" }));
		await expect(stages.getAllByRole("listitem")).toHaveLength(4);
		await expect(stages.getByText("58")).toBeVisible();
		const selection = canvas.getByRole("button", { name: "5 of 67, longest runs first" });
		await userEvent.click(selection);
		const order = within(await screen.findByRole("dialog", { name: "How the queue is sorted" }));
		await expectSettledVisible(order.getByRole("link", { name: /Longest wait · #1436/u }));
		await expect(order.getByRole("link", { name: /Next up · #1431/u })).toHaveAttribute(
			"href",
			expect.stringContaining("detail="),
		);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(selection).toHaveFocus());
	},
});
export const RepeatedTimeouts = meta.story({
	args: { queue: { status: "ready", queue: loads.pileup } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Attempt 4")).toBeVisible();
		const rows = within(canvas.getByRole("list", { name: "Work queue" })).getAllByRole("listitem");
		await expect(rows[0]).toHaveTextContent("Usually under 31 min");
		await expect(canvas.getByText("18 of 24 reached the time limit")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /All failed reviews/u })).toHaveAttribute(
			"href",
			expect.stringContaining("FAILED"),
		);
	},
});
export const NoModel = meta.story({
	args: { queue: { status: "ready", queue: loads.noModel } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
		await expect(canvas.getByText(/Nothing is running/u)).toBeVisible();
	},
});
export const NarrowQueue = meta.story({
	args: InProgress.composed.args,
	globals: { viewport: { value: "reflow" } },
});
export const DeliberateRecovery = meta.story({
	args: { queue: { status: "ready", queue: loads.draining } },
});
export const Delayed = meta.story({
	args: {
		queue: {
			status: "ready",
			queue: {
				...idleReviewQueue,
				finishedLastHour: 0,
				profile: { ...loads.delayed.profile, next: [] },
				oldestWaitingSince: new Date(asOf.getTime() - 4_200_000),
				waiting: 1,
				head: [
					{
						...reviewQueueHead.waitingLong,
						since: new Date(asOf.getTime() - 4_200_000),
						delayReason: "SOURCE_PAUSED",
					},
				],
			},
		},
	},
});
export const Held = meta.story({
	args: {
		queue: {
			status: "ready",
			queue: {
				...loads.idle,
				profile: {
					...loads.idle.profile,
					flow: { ...loads.idle.profile.flow, verdict: "BLOCKED" },
				},
				heldForBudget: 1,
				head: [{ ...reviewQueueHead.waitingLong, heldForBudget: true, delayReason: "BUDGET" }],
			},
		},
	},
});
export const Loading = meta.story({
	args: {
		queue: { status: "loading" },
		mentoring: { status: "loading" },
		comparisons: { status: "loading" },
	},
});
export const Unavailable = meta.story({
	args: {
		mentoring: { status: "error", error: new Error("Unavailable"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("No reviews running or queued")).toBeNull();
	},
});
