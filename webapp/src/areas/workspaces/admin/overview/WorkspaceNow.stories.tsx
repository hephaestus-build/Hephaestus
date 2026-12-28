import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

import {
	busyReviewQueue,
	idleReviewQueue,
	reviewQueueHead,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { WorkspaceNow } from "./WorkspaceNow";

const { asOf } = busyReviewQueue;
const meta = preview.meta({
	component: WorkspaceNow,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "orbit",
		queue: { status: "ready", queue: idleReviewQueue },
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
export const Idle = meta.story({});
/** A live review, mentoring support and a test of a saved case. */
export const InProgress = meta.story({
	args: {
		queue: {
			status: "ready",
			queue: {
				...busyReviewQueue,
				waiting: 1,
				heldForBudget: 0,
				head: [
					{
						...reviewQueueHead.runningLong,
						people: [
							{
								accountId: "7",
								displayName: "Ada Lovelace",
								providerLogin: "ada",
								avatarUrl: null,
							},
						],
						progress: {
							practicesEnded: 2,
							practicesTotal: 5,
							continuing: false,
							stage: "CHECKING",
						},
						attempt: 2,
						models: "GPT-4o",
						tokens: 8814,
					},
					{
						...reviewQueueHead.runningShort,
						operation: "MENTORING",
						people: [
							{
								accountId: "11",
								displayName: "Alan Turing",
								providerLogin: "alan",
								avatarUrl: null,
							},
						],
						models: "GPT-4o mini",
						tokens: 1221,
					},
					{
						...reviewQueueHead.waitingLong,
						people: [
							{
								accountId: "14",
								displayName: "Katherine Johnson",
								providerLogin: "katherine",
								avatarUrl: null,
							},
						],
					},
				],
			},
		},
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
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Ada Lovelace", { exact: false })).toBeVisible();
		await expect(canvas.getByRole("meter", { name: "Practices finished" })).toHaveAttribute(
			"aria-valuenow",
			"2",
		);
		await expect(canvas.getByText("4 running")).toBeVisible();
		await expect(canvas.getByText("Lee Park")).toBeVisible();
		await expect(canvas.getByText("1 min 21 s")).toBeVisible();
		await expect(canvas.getByText("Test 2 · running")).toBeVisible();
		await expect(canvas.getByText("Test 1 · completed")).toBeVisible();
	},
});
/** The state totals come from the full queue even when the head has no room for held work. */
export const BusyQueue = meta.story({
	args: {
		queue: {
			status: "ready",
			queue: {
				...busyReviewQueue,
				waiting: 40,
				head: [
					reviewQueueHead.runningLong,
					reviewQueueHead.runningShort,
					reviewQueueHead.waitingLong,
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "40 waiting" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "View all 40 reviews waiting" })).toHaveAttribute(
			"href",
			expect.stringContaining("queueState=WAITING"),
		);
		await expect(canvas.getByRole("link", { name: "Check budget" })).toBeVisible();
	},
});
export const Delayed = meta.story({
	args: {
		queue: {
			status: "ready",
			queue: {
				...idleReviewQueue,
				finishedLastHour: 0,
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
				...idleReviewQueue,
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
		await expect(canvas.queryByText("Nothing waits or runs.")).toBeNull();
	},
});
