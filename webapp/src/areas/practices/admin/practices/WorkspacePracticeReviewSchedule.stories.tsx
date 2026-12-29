import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { WorkOption } from "@/api/types.gen";
import { WorkOptionsContext } from "@/lib/work-options";

import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";
import { expectClosedSelectShows } from "@/test/controls";

import {
	boardOption,
	documentOption,
	reviewSchedule as schedule,
	reviewBatch as batch,
} from "./review/fixtures";
import { WorkspacePracticeReviewSchedule } from "./WorkspacePracticeReviewSchedule";

const meta = preview.meta({
	component: WorkspacePracticeReviewSchedule,
	parameters: {
		layout: "padded",
		chromatic: { viewports: [1440] },
	},
	args: {
		workspaceSlug: "aet",
		schedules: [],
		recentBatches: [],
		scheduleLoad: { status: "ready" },
		runLoad: { status: "ready" },
		onCreate: fn(),
		onReplace: fn(),
		onSetEnabled: fn(),
		onDelete: fn(),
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
	play: async ({ canvas }) => {
		await expectClosedSelectShows(canvas, /Kind of work/u, "Documents");
		await expect(canvas.getByRole("button", { name: "Start checking documents" })).toBeEnabled();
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
		await expect(
			canvas.getByText("None of the available kinds of work support recurring checks."),
		).toBeVisible();
		await expect(canvas.queryByRole("combobox", { name: /Kind of work/u })).toBeNull();
	},
});

export const Empty = meta.story({
	parameters: {
		chromatic: { viewports: [320, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/nothing is checked on a schedule/iu)).toBeVisible();
		await expectClosedSelectShows(canvas, /Kind of work/u, "Code changes");
		await expectClosedSelectShows(canvas, /How often/u, "Every day");
		await expect(canvas.getByRole("button", { name: "Start checking code changes" })).toBeVisible();
		await expect(canvas.getByText(/not just the first/iu)).toBeVisible();
		// The reviews a repository schedule starts are one link away.
		await expect(canvas.getByRole("link", { name: "View repository reviews" })).toHaveAttribute(
			"href",
			"/w/aet/admin/practices/reviews?kind=SCAN",
		);
		await expectNoPageOverflow();
	},
});

export const WeeklyOffersAFullWeek = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: /How often/u }));
		await userEvent.click(await screen.findByRole("option", { name: "Every week" }));

		await expectClosedSelectShows(canvas, /How far back/u, "The last 7 days");
	},
});

export const RepositoryScanNeedsABudget = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: /Kind of work/u }));
		await userEvent.click(await screen.findByRole("option", { name: "Codebases" }));
		await expect(canvas.queryByRole("combobox", { name: /How far back/u })).not.toBeInTheDocument();

		const start = canvas.getByRole("button", { name: "Start checking codebases" });
		await userEvent.click(start);
		await expect(canvas.getByText(/Enter an amount in US dollars/u)).toBeVisible();
		await expect(args.onCreate).not.toHaveBeenCalled();

		await userEvent.type(
			canvas.getByRole("textbox", { name: "Budget for all codebases (USD)" }),
			"25",
		);
		await userEvent.click(start);
		await expect(args.onCreate).toHaveBeenCalledWith({
			itemKind: "scm.repository",
			cadence: "DAILY",
			lookbackDays: null,
			budgetUsd: "25",
			enabled: true,
		});
	},
});

export const Running = meta.story({
	args: { schedules: [schedule()] },
	parameters: {
		chromatic: { viewports: [320, 1440] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/every day, covering the last 2 days/iu)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Pause checking code changes" }));
		await expect(args.onSetEnabled).toHaveBeenCalledWith(args.schedules[0], false);
		await expect(
			canvas.getByRole("button", { name: "Delete the recurring check on code changes" }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** While a change saves, no action of the row starts another one. */
export const SavingAChange = meta.story({
	args: { schedules: [schedule()], pending: { scheduleId: schedule().id, action: "toggle" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Pause checking code changes" }),
		).toHaveAttribute("aria-busy", "true");
		for (const name of [
			"Edit the recurring check on code changes",
			"Delete the recurring check on code changes",
		]) {
			await expect(canvas.getByRole("button", { name })).toBeDisabled();
		}
	},
});

/** Deleting cannot be undone, so it asks first and names the check. */
export const DeleteAsksFirst = meta.story({
	args: { schedules: [schedule()] },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Delete the recurring check on code changes" }),
		);
		const dialog = await screen.findByRole("alertdialog", {
			name: "Delete the recurring check on code changes?",
		});
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveTextContent(
			"This deletes the schedule and its settings. You cannot undo this. To stop checking for a while, pause it instead.",
		);
		await expect(args.onDelete).not.toHaveBeenCalled();
	},
});

/** Cancel keeps the check; only the confirm button deletes it. A paused check is not told to pause. */
export const DeleteAfterConfirming = meta.story({
	args: { schedules: [schedule({ enabled: false })] },
	play: async ({ args, canvas, userEvent }) => {
		const remove = canvas.getByRole("button", {
			name: "Delete the recurring check on code changes",
		});
		await userEvent.click(remove);
		let dialog = await screen.findByRole("alertdialog");
		await expect(dialog).not.toHaveTextContent(/pause it instead/u);
		await userEvent.click(within(dialog).getByRole("button", { name: "Cancel" }));
		await expectDismissed("alertdialog");
		await expect(args.onDelete).not.toHaveBeenCalled();

		await userEvent.click(remove);
		dialog = await screen.findByRole("alertdialog");
		await userEvent.click(within(dialog).getByRole("button", { name: "Delete recurring check" }));
		await expect(args.onDelete).toHaveBeenCalledWith(args.schedules[0]);
		await expectDismissed("alertdialog");
	},
});

export const NotRunYet = meta.story({
	args: { schedules: [schedule({ lastRunAt: null })] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/has not tried a scheduled check yet/iu)).toBeVisible();
	},
});

export const Paused = meta.story({
	args: { schedules: [schedule({ enabled: false })] },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/nothing is being checked/iu)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Resume checking code changes" }));
		await expect(args.onSetEnabled).toHaveBeenCalledWith(args.schedules[0], true);
	},
});

export const PausedBeforeItEverRan = meta.story({
	args: { schedules: [schedule({ enabled: false, lastRunAt: null })] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Every day, covering the last 2 days. Paused, so nothing is being checked. It has not tried a scheduled check yet.",
			),
		).toBeVisible();
	},
});

/** Cancel restores the trigger and discards edits before the next visit. */
export const CancelEdit = meta.story({
	args: { schedules: [schedule({ enabled: false })] },
	play: async ({ canvas, userEvent, args }) => {
		const edit = canvas.getByRole("button", { name: /^Edit the recurring check/u });
		await userEvent.click(edit);
		await expect(edit).toHaveAttribute("aria-expanded", "true");
		await userEvent.click(canvas.getByRole("switch", { name: "Keep checking" }));
		await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		await expect(edit).toHaveFocus();
		await expect(edit).toHaveAttribute("aria-expanded", "false");
		await expect(args.onReplace).not.toHaveBeenCalled();
		await userEvent.keyboard("{Enter}");
		await expect(canvas.getByRole("switch", { name: "Keep checking" })).not.toBeChecked();
	},
});

export const EditAndResume = meta.story({
	args: { schedules: [schedule({ enabled: false })] },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Edit the recurring check on code changes" }),
		);
		const keepChecking = canvas.getByRole("switch", { name: "Keep checking" });
		await expect(keepChecking).not.toBeChecked();
		await userEvent.click(keepChecking);
		await userEvent.click(canvas.getByRole("button", { name: "Save schedule" }));
		await expect(args.onReplace).toHaveBeenCalledWith(args.schedules[0], {
			itemKind: "scm.pull_request",
			cadence: "DAILY",
			lookbackDays: 2,
			budgetUsd: null,
			enabled: true,
		});
	},
});

const project = {
	provider: "GITLAB",
	kind: "scm.repository",
	group: "Codebases",
	name: { one: "project", many: "projects" },
	part: { one: "file", many: "files" },
	roles: [],
	events: [],
	peopleRoles: [],
	onWork: [],
	sources: [],
} satisfies WorkOption;

export const RepositoryReviews = meta.story({
	decorators: [
		(Story) => (
			<WorkOptionsContext value={[project]}>
				<Story />
			</WorkOptionsContext>
		),
	],
	args: {
		schedules: [
			schedule({
				id: "44444444-4444-4444-4444-444444444444",
				itemKind: "scm.repository",
				cadence: "WEEKLY",
				lookbackDays: null,
				budgetUsd: "25",
			}),
		],
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				/every week, reviewing each project in the review scope, up to \$25 for all projects/iu,
			),
		).toBeVisible();
	},
});

export const EveryKindScheduled = meta.story({
	args: {
		schedules: [
			schedule(),
			schedule({
				id: "33333333-3333-3333-3333-333333333333",
				itemKind: "scm.issue",
				cadence: "WEEKLY",
				lookbackDays: 7,
			}),
			schedule({
				id: "44444444-4444-4444-4444-444444444444",
				itemKind: "scm.repository",
				lookbackDays: null,
				budgetUsd: "25",
			}),
		],
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.queryByRole("button", { name: /start checking/iu }),
		).not.toBeInTheDocument();
	},
});

export const Loading = meta.story({
	args: { scheduleLoad: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Start checking code changes" }),
		).toBeDisabled();
	},
});

export const Error = meta.story({
	args: {
		scheduleLoad: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/could not load recurring checks/iu)).toBeVisible();
		await expect(canvas.getByText(/keep running/iu)).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
		// A failed read knows nothing of what is scheduled, so it neither says nothing is nor adds one.
		await expect(canvas.queryByText("Nothing is checked on a schedule")).not.toBeInTheDocument();
		await expect(
			canvas.getByRole("button", { name: "Start checking code changes" }),
		).toBeDisabled();
	},
});

export const RunLimitReached = meta.story({
	args: {
		schedules: [schedule({ itemKind: "scm.repository", lookbackDays: null, budgetUsd: "1" })],
		recentBatches: [
			batch({
				origin: "SCHEDULE",
				scheduleId: schedule().id,
				itemKind: "scm.repository",
				status: "BUDGET_EXHAUSTED",
				skippedCount: 2,
				skipReasonCounts: [{ reason: "OUT_OF_REVIEW_SCOPE", count: 2 }],
				from: null,
				to: null,
				budgetUsd: "1",
				finishedAt: new Date("2026-08-09T02:18:00Z"),
			}),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Run limit reached")).toBeVisible();
		await expect(
			canvas.getByText("2 skipped. 2 — The work is outside the workspace’s review scope."),
		).toBeVisible();
		await expect(canvas.getByText(/Later scheduled checks can start new runs/u)).toBeVisible();
		await expect(canvas.getByText("Schedule on")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: /^Resume/u })).not.toBeInTheDocument();
		await expectNoPageOverflow();
	},
});

export const RunStatusUnavailable = meta.story({
	args: {
		schedules: [schedule()],
		runLoad: { status: "error", error: { status: 503 }, pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load recent run statuses")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /Pause checking/u })).toBeEnabled();
		await expect(canvas.getByRole("button", { name: /^Edit /u })).toBeEnabled();
	},
});
