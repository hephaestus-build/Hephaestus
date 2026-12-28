import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { SyncJob } from "@/api/types.gen";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { hoursBefore, minutesBefore, secondsAfter } from "@/stories/story-clock";

import { WorkspaceSyncJobsTable } from "./WorkspaceSyncJobsTable";

const runningJob: SyncJob = {
	id: 3,
	type: "RECONCILIATION",
	trigger: "MANUAL",
	status: "RUNNING",
	cancelRequested: false,
	createdAt: hoursBefore(2),
	startedAt: secondsAfter(hoursBefore(2), 5),
	itemsProcessed: 4,
	itemsTotal: 12,
};

const failedJob: SyncJob = {
	id: 1,
	type: "INITIAL",
	trigger: "LIFECYCLE",
	status: "FAILED",
	cancelRequested: false,
	createdAt: hoursBefore(315),
	startedAt: hoursBefore(315),
	finishedAt: secondsAfter(hoursBefore(315), 72),
	errorSummary: "GitHub API rate limit exceeded after 3 retries",
};

const jobs: SyncJob[] = [
	runningJob,
	{
		id: 2,
		type: "RECONCILIATION",
		trigger: "SCHEDULED",
		status: "SUCCEEDED",
		cancelRequested: false,
		createdAt: hoursBefore(34),
		startedAt: hoursBefore(34),
		finishedAt: secondsAfter(hoursBefore(34), 270),
		itemsProcessed: 40,
		itemsTotal: 40,
	},
	failedJob,
];

/** One row per job status, including the duration edges (a queued PENDING row has no duration, and one that started waits to continue). */
const allStatuses: SyncJob[] = [
	{
		id: 61,
		type: "RECONCILIATION",
		trigger: "SCHEDULED",
		status: "PENDING",
		cancelRequested: false,
		createdAt: hoursBefore(1),
		startedAt: hoursBefore(1),
	},
	{
		id: 60,
		type: "RECONCILIATION",
		trigger: "SCHEDULED",
		status: "PENDING",
		cancelRequested: false,
		createdAt: hoursBefore(1),
	},
	{
		id: 50,
		type: "RECONCILIATION",
		trigger: "MANUAL",
		status: "RUNNING",
		cancelRequested: false,
		createdAt: minutesBefore(61),
		startedAt: secondsAfter(minutesBefore(61), 10),
		itemsProcessed: 7,
		itemsTotal: 20,
	},
	{
		id: 40,
		type: "INITIAL",
		trigger: "LIFECYCLE",
		status: "SUCCEEDED",
		cancelRequested: false,
		createdAt: hoursBefore(4),
		startedAt: hoursBefore(4),
		finishedAt: secondsAfter(hoursBefore(4), 300),
		itemsProcessed: 128,
		itemsTotal: 128,
	},
	{
		id: 30,
		type: "RECONCILIATION",
		trigger: "SCHEDULED",
		status: "SUCCEEDED_WITH_WARNINGS",
		cancelRequested: false,
		createdAt: hoursBefore(34),
		startedAt: hoursBefore(34),
		finishedAt: secondsAfter(hoursBefore(34), 200),
		itemsProcessed: 39,
		itemsTotal: 40,
		errorSummary: "1 repository skipped: access revoked",
	},
	{
		id: 20,
		type: "BACKFILL",
		trigger: "MANUAL",
		status: "CANCELLED",
		cancelRequested: true,
		createdAt: hoursBefore(46),
		startedAt: hoursBefore(46),
		finishedAt: secondsAfter(hoursBefore(46), 45),
		itemsProcessed: 12,
	},
	{
		id: 10,
		type: "INITIAL",
		trigger: "SYSTEM",
		status: "FAILED",
		cancelRequested: false,
		createdAt: hoursBefore(315),
		startedAt: hoursBefore(315),
		finishedAt: secondsAfter(hoursBefore(315), 72),
		errorSummary:
			"GitHub API rate limit exceeded after 3 retries; the backoff window did not clear before the job deadline, so the pass was abandoned and will be retried on the next scheduled reconciliation.",
	},
];

const meta = preview.meta({
	component: WorkspaceSyncJobsTable,
	args: { state: { status: "ready" } },
	parameters: { layout: "padded" },
});

export const Default = meta.story({ args: { jobs } });

export const FollowedRun = meta.story({
	args: { jobs: allStatuses, followedJobId: 50 },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("row", { name: /this run/iu })).toHaveTextContent("Running");
	},
});

/** Every status the wire can report, including the queued/no-duration and warning edges. */
export const AllStatuses = meta.story({
	args: { jobs: allStatuses },
	play: async ({ canvas }) => {
		for (const label of [
			"Pending",
			"Running",
			"Succeeded",
			"Succeeded with warnings",
			"Failed",
			"Canceled",
		]) {
			await expect(canvas.getByText(label)).toBeVisible();
		}
	},
});

/** Type and trigger are one phrase, not two columns — the second repeated one word down every row. */
export const TypeCarriesTrigger = meta.story({
	args: { jobs },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("columnheader", { name: "Trigger" })).toBeNull();
		await expect(canvas.getAllByText("Reconciliation", { exact: false }).length).toBeGreaterThan(0);
		const phrases = canvas
			.getAllByRole("cell")
			.filter((cell) => /\S · scheduled$/iu.test(cell.textContent));
		await expect(phrases.length).toBeGreaterThan(0);
	},
});

/** The start time is relative for scanning and absolute for grepping a log — hover gets the instant. */
export const StartedRevealsAbsoluteTime = meta.story({
	args: { jobs },
	play: async ({ canvas }) => {
		const [firstRelativeStart] = canvas.getAllByText(/ago$/u);
		if (!firstRelativeStart) {
			throw new Error("No row rendered a relative start time");
		}
		await userEvent.hover(firstRelativeStart);
		await expectSettledVisible(await screen.findByText(/\d{4}, \d{2}:\d{2}:\d{2}$/u));
	},
});

/** Press the error icon to read the failure. Escape closes it and keeps focus on that run. */
export const ErrorHover = meta.story({
	name: "Error details",
	args: { jobs: allStatuses },
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("button", { name: "Show error for sync 10" });
		await userEvent.click(trigger);
		await expect(await screen.findByRole("dialog", { name: "Sync error" })).toBeVisible();
		await expectSettledVisible(await screen.findByText(/rate limit exceeded after 3 retries/iu));
		await userEvent.keyboard("{Escape}");
		await expectDismissed("dialog");
		await expect(trigger).toHaveFocus();
	},
});

/** A job that persisted a progress report expands to it; one with nothing to show grows no chevron. */
export const ExpandProgressDetail = meta.story({
	args: {
		jobs: [
			{
				...runningJob,
				progress: {
					phase: "pullRequests",
					currentStep: "Backfilling ls1intum/Artemis: issues #4812 → #3200",
					currentRepository: "ls1intum/Artemis",
					unitsCompleted: 1612,
					unitsTotal: 4812,
				},
			},
			failedJob,
		],
	},
	play: async ({ canvas }) => {
		// Only the job with a progress report is expandable.
		await expect(canvas.getAllByRole("button", { name: /show details for sync/iu })).toHaveLength(
			1,
		);
		await userEvent.click(canvas.getByRole("button", { name: /show details for sync 3/iu }));
		await expectSettledVisible(await canvas.findByText(/backfilling ls1intum\/artemis/iu));
		canvas.getByText("Pull requests");
		await expect(canvas.getByText("Units in phase")).toBeVisible();
		await expect(canvas.getByText(/1,612 \/ 4,812/u)).toBeVisible();
	},
});

export const WarningDetail = meta.story({
	args: {
		jobs: [
			{
				...failedJob,
				status: "SUCCEEDED_WITH_WARNINGS",
				errorSummary: undefined,
				progress: {
					phase: "repositories",
					currentStep: "Project discovery stopped at the provider rate limit.",
					currentRepository: "example-team",
				},
			},
		],
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /show details for sync 1/iu }));
		await expectSettledVisible(
			await canvas.findByText("Project discovery stopped at the provider rate limit."),
		);
		canvas.getByText("Repositories");
		canvas.getByText("example-team");
		await expect(canvas.queryByRole("button", { name: /show error/iu })).not.toBeInTheDocument();
	},
});

export const Loading = meta.story({
	args: { jobs: [], state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Sync jobs", busy: true })).toBeVisible();
	},
});
export const ErrorState = meta.story({
	args: {
		jobs: [],
		state: { status: "error", pending: false, error: new Error("Network error"), onRetry: fn() },
	},
	play: async ({ canvas, args }) => {
		await expect(canvas.queryByRole("table")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.state.status === "error" && args.state.onRetry).toHaveBeenCalledOnce();
	},
});
export const Empty = meta.story({
	args: { jobs: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No syncs yet")).toBeVisible();
		await expect(
			canvas.getByText(
				"You’ll see the first sync here, along with automatic checks for changes and any syncs you start.",
			),
		).toBeVisible();
	},
});

/** A failed refresh keeps the jobs last read, with their warnings, under the failure. */
export const RefreshFailed = meta.story({
	args: {
		jobs: allStatuses,
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		canvas.getByText("The sync history may be out of date");
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
		canvas.getByRole("button", { name: "Show error for sync 30" });
		await expect(canvas.queryByText("We could not load the sync history")).not.toBeInTheDocument();
	},
});

export const RefreshRetrying = meta.story({
	args: {
		jobs: allStatuses,
		state: {
			status: "ready",
			refreshFailure: { error: { status: 503 }, pending: true, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		canvas.getByRole("button", { name: "Show error for sync 30" });
	},
});

export const Paged = meta.story({
	args: { jobs, page: 1, totalPages: 4, onPageChange: fn() },
});

export const FirstPage = meta.story({
	args: { jobs, page: 0, totalPages: 4, onPageChange: fn() },
	play: async ({ canvas }) => {
		canvas.getByRole("navigation", { name: "pagination" });
		await expect(canvas.queryByText(/Page \d+ of \d+/u)).toBeNull();
	},
});
