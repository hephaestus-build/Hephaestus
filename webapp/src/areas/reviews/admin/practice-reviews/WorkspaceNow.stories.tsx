import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { Stateful } from "@/stories/stateful";
import { busyReviewQueue, idleReviewQueue, reviewQueueHead } from "./fixtures";
import { WorkspaceNow } from "./WorkspaceNow";

const { asOf } = busyReviewQueue;
const quiet = { status: "ready", activity: { asOf, active: [], turns: 0 } } as const;
const meta = preview.meta({
	component: WorkspaceNow,
	render: (args) => (
		<Stateful initial={args.selected}>
			{(selected, setSelected) => (
				<WorkspaceNow
					{...args}
					selected={selected}
					onSelect={(id) => {
						setSelected(id);
						args.onSelect(id);
					}}
				/>
			)}
		</Stateful>
	),
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "orbit",
		queue: { status: "ready", queue: idleReviewQueue },
		mentoring: { status: "ready", activity: { ...quiet.activity, active: [] } },
		comparisons: { status: "ready", comparisons: [] },
		comparison: {
			status: "ready",
			tests: [1, 2].map((version) => ({
				version,
				reviewId: String(version),
				practiceVersionId: String(version),
				state: version === 1 ? "FINISHED" : "RUNNING",
				questions: [],
			})),
		},
		onSelect: fn(),
	},
});
/** All three reads must succeed before the workspace can appear idle. */
export const Idle = meta.story({});
/** A live review, mentoring support and a test of a saved case. Only the review names a person. */
export const InProgress = meta.story({
	args: {
		queue: {
			status: "ready",
			queue: {
				...busyReviewQueue,
				waiting: 1,
				heldForBudget: 0,
				head: [
					reviewQueueHead.runningLong,
					{ ...reviewQueueHead.runningShort, operation: "MENTORING" },
					reviewQueueHead.waitingLong,
				],
			},
		},
		mentoring: {
			status: "ready",
			activity: {
				asOf,
				turns: 21,
				active: [
					{
						count: 1,
						state: "LEASED",
						operation: "TURN",
						since: new Date(asOf.getTime() - 34_000),
					},
				],
			},
		},
		comparisons: {
			status: "ready",
			comparisons: [{ comparisonId: "saved", startedAt: asOf, running: true }],
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Sam Lee", { exact: false })).toBeVisible();
		await expect(canvas.getByText("Mentoring · 1 turn")).toBeVisible();
		const toggle = canvas.getByRole("button", { name: /Calibration comparison/u });
		toggle.focus();
		await userEvent.keyboard("{Enter}");
		await expect(await canvas.findByText("Version 2")).toBeVisible();
		await userEvent.keyboard("{Enter}");
		await expect(toggle).toHaveAttribute("aria-expanded", "false");
	},
});
export const Expanded = meta.story({
	args: {
		...InProgress.composed.args,
		selected: "saved",
	},
});
export const Held = meta.story({
	args: {
		queue: {
			status: "ready",
			queue: { ...idleReviewQueue, heldForBudget: 1, head: [reviewQueueHead.scanJob] },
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
