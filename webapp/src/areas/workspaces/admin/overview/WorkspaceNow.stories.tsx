import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";

import {
	busyReviewQueue,
	idleReviewQueue,
	reviewQueueHead,
} from "@/areas/reviews/admin/practice-reviews/fixtures";
import { activityPeriod } from "./overview-activity-fixtures";
import { WorkspaceNow } from "./WorkspaceNow";

const { asOf } = busyReviewQueue;
const busyDays = activityPeriod("busy", "30d").activity.days;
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
		baseline: busyDays,
		queue: {
			status: "ready",
			queue: {
				...busyReviewQueue,
				waiting: 1,
				heldForBudget: 0,
				profile: { arrived: 2, finished: 1, groups: [], next: [] },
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
		baseline: busyDays,
		queue: {
			status: "ready",
			queue: {
				...busyReviewQueue,
				waiting: 40,
				oldestWaitingSince: new Date(asOf.getTime() - 740_000),
				profile: {
					arrived: 26,
					finished: 12,
					groups: [
						{
							operation: "REVIEW",
							state: "WAITING",
							amount: 32,
							underMinute: 6,
							oneToFive: 20,
							fiveOrMore: 6,
						},
						{
							operation: "MENTORING",
							state: "WAITING",
							amount: 8,
							underMinute: 3,
							oneToFive: 4,
							fiveOrMore: 1,
						},
						{
							operation: "REVIEW",
							state: "RUNNING",
							amount: 2,
							underMinute: 0,
							oneToFive: 1,
							fiveOrMore: 1,
						},
						{
							operation: "REVIEW",
							state: "HELD",
							amount: 1,
							underMinute: 0,
							oneToFive: 1,
							fiveOrMore: 0,
						},
					],
					next: [
						reviewQueueHead.waitingShort,
						reviewQueueHead.waitingLong,
						{ ...reviewQueueHead.waitingNew, operation: "MENTORING" },
					],
				},
				head: [
					{
						...reviewQueueHead.runningLong,
						since: new Date(asOf.getTime() - 506_000),
						models: "GPT-4o",
						tokens: 18_453,
						progress: {
							practicesEnded: 4,
							practicesTotal: 5,
							continuing: false,
							stage: "CHECKING",
						},
					},
					{
						...reviewQueueHead.runningShort,
						models: "GPT-4o mini",
						tokens: 2107,
						progress: {
							practicesEnded: 1,
							practicesTotal: 3,
							continuing: false,
							stage: "CHECKING",
						},
					},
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
		await expect(canvas.getByText("26 requested · 12 finished")).toBeVisible();
		await expect(canvas.getByRole("link", { name: "1 review on hold" })).toHaveAttribute(
			"href",
			expect.stringContaining("queueState=HELD"),
		);
		await expect(canvas.getByText("Waiting for budget")).toBeVisible();
		await expect(canvas.getAllByText("Long run.")).toHaveLength(1);
		await expect(canvas.getByText("32")).toBeVisible();
		await expect(canvas.getByText("5 min or more")).toBeVisible();
		const queue = canvas.getByRole("list", { name: "waiting operations" });
		const links = queue.querySelectorAll("a");
		await expect(links).toHaveLength(3);
		await expect(links[0]).toHaveAttribute("title", reviewQueueHead.waitingShort.item.title);
		await expect(links[1]).toHaveAttribute("title", reviewQueueHead.waitingLong.item.title);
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
				profile: { arrived: 0, finished: 0, groups: [], next: [] },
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
