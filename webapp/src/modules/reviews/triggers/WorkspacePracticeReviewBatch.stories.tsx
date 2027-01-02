import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { ITEM_KIND } from "@/domain/items/item-kinds";
import { WorkOptionsContext } from "@/domain/items/work-options";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

import { expectNoPageOverflow } from "@/stories/reflow";
import { expectClosedSelectShows } from "@/test/controls";

import { boardOption, documentOption, reviewBatch as batch } from "./review-settings-fixtures";
import { WorkspacePracticeReviewBatch } from "./WorkspacePracticeReviewBatch";

const meta = preview.meta({
	component: WorkspacePracticeReviewBatch,
	parameters: {
		layout: "padded",
		chromatic: { viewports: [1440] },
	},
	args: {
		batches: [],
		totalBatches: 0,
		load: { status: "ready" },
		onEstimate: fn(),
		onChangeStatus: fn(),
	},
	decorators: [
		(Story) => (
			<div className="mx-auto w-full max-w-3xl">
				<Story />
			</div>
		),
	],
});

export const Documents = meta.story({
	decorators: [
		(Story) => (
			<WorkOptionsContext value={[documentOption, boardOption]}>
				<Story />
			</WorkOptionsContext>
		),
	],
	play: async ({ canvas, args, userEvent }) => {
		await expectClosedSelectShows(canvas, /Kind of work/u, "Documents");
		await userEvent.click(canvas.getByRole("button", { name: /^Estimate/u }));
		await expect(args.onEstimate).toHaveBeenCalledWith(
			expect.objectContaining({ itemKind: "outline.document" }),
		);
	},
});

export const SubmittedBoardsOnly = meta.story({
	decorators: [
		(Story) => (
			<WorkOptionsContext value={[boardOption]}>
				<Story />
			</WorkOptionsContext>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews of past work are unavailable")).toBeVisible();
		await expect(canvas.queryByRole("combobox", { name: /Kind of work/u })).toBeNull();
	},
});

export const Empty = meta.story({
	parameters: {
		chromatic: { viewports: [320, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/nothing is reviewed until you confirm/iu)).toBeVisible();
		await expectClosedSelectShows(canvas, /Kind of work/u, "Code changes");
		await expectClosedSelectShows(canvas, /How far back/u, "The last 30 days");
		await expect(canvas.getByText("No past work reviewed yet")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const AwaitingConfirmation = meta.story({
	args: { batches: [batch()] },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("128 code changes")).toBeVisible();
		await expect(canvas.getByText("$15.36")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /review 128 code changes/iu }));
		await expect(args.onChangeStatus).toHaveBeenCalledWith(args.batches[0], "RUNNING");
	},
});

export const DiscardingEstimate = meta.story({
	args: { batches: [batch()], pending: "CANCELLED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Discard estimate" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		const start = canvas.getByRole("button", { name: /review 128 code changes/iu });
		await expect(start).toBeDisabled();
		await expect(start).not.toHaveAttribute("aria-busy");
	},
});

export const CostUnknown = meta.story({
	args: { batches: [batch({ estimatedCostUsd: null })] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unknown")).toBeVisible();
	},
});

export const NothingInRange = meta.story({
	args: { batches: [batch({ estimatedItems: 0, estimatedCostUsd: "0" })] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /nothing to review/iu })).toBeDisabled();
		await expect(canvas.getByText(/discard this estimate and try a longer one/iu)).toBeVisible();
	},
});

export const Running = meta.story({
	args: { batches: [batch({ status: "RUNNING", submittedCount: 40 })] },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Pause" }));
		await expect(args.onChangeStatus).toHaveBeenCalledWith(args.batches[0], "PAUSED");
	},
});

export const SomeCouldNotBeRead = meta.story({
	args: {
		batches: [batch({ status: "RUNNING", submittedCount: 40, skippedCount: 12, failedCount: 3 })],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/3 could not be read, so were not reviewed/iu)).toBeVisible();
		await expect(canvas.getByText("12 skipped. 12 with no recorded reason.")).toBeVisible();
	},
});

export const PausedOnBudget = meta.story({
	args: {
		batches: [
			batch({
				status: "PAUSED",
				pauseReason: "BUDGET_EXHAUSTED",
				submittedCount: 40,
			}),
		],
	},
	parameters: {
		chromatic: { viewports: [320, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<WorkspacePracticeReviewBatch
					{...args}
					batches={
						updated
							? args.batches
							: args.batches.map((item) => ({ ...item, status: "RUNNING", pauseReason: null }))
					}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ args, canvas, userEvent }) => {
		await expectAlertUpdate(canvas, "Paused, not skipping", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(canvas.getByText(/nothing has been skipped/iu)).toBeVisible();
		await expect(canvas.queryByText(/\d+ skipped\./u)).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Resume" }));
		await expect(args.onChangeStatus).toHaveBeenCalledWith(args.batches[0], "RUNNING");
		await expectNoPageOverflow();
	},
});

export const ScheduleBatchesStayWithTheirSchedule = meta.story({
	args: { batches: [batch({ origin: "SCHEDULE", status: "RUNNING", scheduleId: "s-1" })] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Reviewing past work")).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: "Estimate this review" })).toBeVisible();
	},
});

export const WithHistory = meta.story({
	args: {
		batches: [
			batch({
				id: "22222222-2222-2222-2222-222222222222",
				status: "COMPLETED",
				submittedCount: 118,
				skippedCount: 12,
				skipReasonCounts: [
					{ reason: "NO_ACTIVE_PRACTICE", count: 7 },
					{ reason: "OUT_OF_REVIEW_SCOPE", count: 3 },
					{ reason: "SOURCE_UNAVAILABLE", count: 2 },
				],
				finishedAt: new Date("2026-08-06T12:00:00Z"),
			}),
			batch({
				id: "33333333-3333-3333-3333-333333333333",
				itemKind: ITEM_KIND.issue,
				status: "CANCELLED",
				estimatedItems: 60,
				submittedCount: 12,
				finishedAt: new Date("2026-08-05T12:00:00Z"),
			}),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Finished")).toBeVisible();
		await expect(canvas.getByText("Stopped")).toBeVisible();
		await expect(canvas.getByText(/7 — No practice could review this work\./u)).toBeVisible();
		await expect(
			canvas.getByText(/3 — The work is outside the workspace’s review scope\./u),
		).toBeVisible();
		await expect(canvas.getByText(/2 — Hephaestus could not access the source\./u)).toBeVisible();
		await expect(canvas.getAllByText(/\d+ skipped\./u)).toHaveLength(1);
	},
});

/** The list is one page of a longer history, and it says so. */
export const OlderReviewsNotListed = meta.story({
	args: {
		...WithHistory.input.args,
		totalBatches: 25,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/23 older reviews are\s+not listed/u)).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { load: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Estimate this review" })).toBeDisabled();
	},
});

export const Error = meta.story({
	args: { load: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/could not load reviews of past work/iu)).toBeVisible();
		await expect(canvas.getByText(/running review is not affected/iu)).toBeVisible();
		// A failed read knows nothing of the history or of a running review.
		await expect(canvas.queryByText("No past work reviewed yet")).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: "Estimate this review" })).toBeDisabled();
	},
});

export const EndedScheduledRunStaysWithItsSchedule = meta.story({
	args: { batches: [batch({ origin: "SCHEDULE", status: "COMPLETED", scheduleId: "s-1" })] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Reviewing past work")).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: "Resume" })).not.toBeInTheDocument();
		await expect(canvas.getByRole("button", { name: "Estimate this review" })).toBeVisible();
	},
});
