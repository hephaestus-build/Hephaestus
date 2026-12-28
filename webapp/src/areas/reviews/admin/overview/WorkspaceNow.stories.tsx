import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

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
		const steps = within(canvas.getByRole("list", { name: "Review stages" }));
		await expect(steps.getAllByRole("listitem")).toHaveLength(6);
		await expect(steps.getAllByText("0")).toHaveLength(6);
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
						models: "GPT-4o mini",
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
							models: "GPT-4o",
							tokens: 3491,
						},
						{
							startedAt: new Date(asOf.getTime() - 81_000),
							state: "RUNNING",
							attempt: 1,
							models: "GPT-4o mini",
						},
					],
				},
			],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Lee Park")).toBeVisible();
		await expect(canvas.getByText("1 of 2 tests completed")).toBeVisible();
		await expect(canvas.queryByText(/GPT-4o/u)).toBeNull();
		const mentoring = canvas.getByRole("button", { name: "Mentoring" });
		await userEvent.click(mentoring);
		const runs = within(await screen.findByRole("dialog", { name: "Mentoring runs" }));
		await expect(runs.getByText("Lee Park")).toBeVisible();
		await expect(runs.getByText("GPT-4o mini")).toBeVisible();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(mentoring).toHaveFocus());
		await userEvent.click(canvas.getByRole("button", { name: "Calibration" }));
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
		await expect(canvas.getByText("+3 more")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Mentoring" }));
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
			within(canvas.getByRole("list", { name: "running operations" })).getAllByRole("listitem"),
		).toHaveLength(4);
		await expect(canvas.getByRole("link", { name: "4 running" })).toHaveAttribute(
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
		await expect(canvas.getByRole("link", { name: "168 waiting" })).toHaveAttribute(
			"href",
			expect.stringContaining("queueState=WAITING"),
		);
	},
});
export const ManyRunning = meta.story({
	args: { queue: { status: "ready", queue: loads.parallel } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("60 running")).toBeVisible();
		await expect(canvas.getByText("58")).toBeVisible();
		await expect(canvas.getByText("Preparing work")).toBeVisible();
		await expect(canvas.getByText("Preparing feedback")).toBeVisible();
		await expect(canvas.queryByRole("list", { name: "running operations" })).toBeNull();
	},
});
export const RepeatedTimeouts = meta.story({
	args: { queue: { status: "ready", queue: loads.pileup } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Try 4")).toBeVisible();
		await expect(
			within(canvas.getByRole("list", { name: "running operations" })).getByText(
				"90% within 31 min",
			),
		).toBeVisible();
		await expect(canvas.getByText("18 of 24 reached the time limit")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /All failed reviews/u })).toHaveAttribute(
			"href",
			expect.stringContaining("FAILED"),
		);
	},
});
export const NoModel = meta.story({ args: { queue: { status: "ready", queue: loads.noModel } } });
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
		await expect(canvas.queryByText("No work running or waiting.")).toBeNull();
	},
});
