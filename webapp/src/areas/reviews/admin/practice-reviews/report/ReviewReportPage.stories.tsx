import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { ApplyAlertUpdate, expectAlertUpdate } from "@/stories/alert-update";

import type { ScanReport } from "@/api/types.gen";
import { utcDayOf, withheldReview } from "@/areas/reviews/admin/practice-reviews/fixtures";
import { UTC_DAY_TITLE, WITHHELD_CONTENT } from "@/areas/reviews/vocabulary/review-content-state";
import { formatCalendarDate } from "@/lib/dates";
import { withStandardPage } from "@/stories/decorators";
import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { expectGenuinelyDisabled } from "@/test/controls";
import { levelsOpenedBy } from "@/test/detail-stack";

import {
	CANCELLED_REPORT,
	CANCELLED_REVIEW,
	COMPLETE_REPORT,
	COMPLETE_REVIEW,
	EMPTY_COUNTS,
	FAILED_REPORT,
	FAILED_REVIEW,
	FIRST_BASELINE_REPORT,
	ITEM_ENTRIES,
	JUDGED_ENTRY,
	METHOD_CHANGED_REPORT,
	PARTIAL_REPORT,
	PARTIAL_REVIEW,
	PROBLEM_ENTRIES,
	QUEUED_REVIEW,
	RUNNING_REPORT,
	RUNNING_REVIEW,
	repositoryReview,
	type RepositoryReview,
	reviewReport,
	SUSPECT_LISTING_REPORT,
	WITHHELD_ENTRY,
	WITHHELD_NO_PROBLEMS_REPORT,
} from "./fixtures";
import { ReviewReportPage } from "./ReviewReportPage";

const list = <T,>(rows: T[]) => ({
	status: "ready" as const,
	rows,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
});

const loaded = (review: RepositoryReview, report: ScanReport) => ({
	status: "ready" as const,
	review,
	report,
});

const meta = preview.meta({
	component: ReviewReportPage,
	parameters: { layout: "fullscreen" },
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "aet",
		reviewId: COMPLETE_REVIEW.id,
		state: loaded(COMPLETE_REVIEW, COMPLETE_REPORT),
		tab: "problems",
		onTabChange: fn(),
		problems: list(PROBLEM_ENTRIES),
		problemFilter: undefined,
		onProblemFilterChange: fn(),
		files: list(ITEM_ENTRIES),
		fileFilter: undefined,
		onFileFilterChange: fn(),
		exportSarif: { pending: false, onRun: fn() },
	},
	argTypes: {
		state: { control: false },
		problems: { control: false },
		files: { control: false },
		exportSarif: { control: false },
	},
	render: (args) => (
		<StatefulPatch initial={{ tab: args.tab }}>
			{(value, patch) => (
				<ReviewReportPage
					{...args}
					tab={value.tab}
					onTabChange={(tab) => {
						patch({ tab });
						args.onTabChange(tab);
					}}
				/>
			)}
		</StatefulPatch>
	),
	tags: ["page"],
});

export const Complete = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("heading", { name: "ls1intum/hephaestus" })).toBeVisible();
		await expect(canvas.getByText("Started by Ada Lovelace")).toBeVisible();
		await expect(canvas.getByText("Budget $10")).toBeVisible();
		for (const state of ["withheld", "not reviewed"]) {
			const section = canvas.getByRole("region", {
				name:
					state === "withheld"
						? "Why practice and file pairs were withheld"
						: "Why practice and file pairs weren’t reviewed",
			});
			await expect(canvas.getByRole("link", { name: `1 ${state}. Show reasons` })).toHaveAttribute(
				"href",
				`#${section.id}`,
			);
		}
		const back = canvas.getByRole<HTMLAnchorElement>("link", { name: "Back to the review" });
		await expect(new URL(back.href).pathname).toBe("/w/aet/reviews");
		await expect(levelsOpenedBy(back)).toStrictEqual([`review:${COMPLETE_REVIEW.id}`]);
		await userEvent.click(canvas.getByRole("button", { name: "Export SARIF" }));
		await expect(args.exportSarif.onRun).toHaveBeenCalledOnce();

		await userEvent.click(canvas.getByRole("tab", { name: "Practices" }));
		await expect(args.onTabChange).toHaveBeenCalledWith("practices");
		await expect(canvas.getByRole("table", { name: "Practices in this review" })).toBeVisible();
	},
});

export const Empty = meta.story({
	args: {
		state: loaded(
			{ ...COMPLETE_REVIEW, counts: { ...EMPTY_COUNTS, files: 0, practiceItemPairs: 0 } },
			{
				...COMPLETE_REPORT,
				counts: { ...EMPTY_COUNTS, files: 0, practiceItemPairs: 0 },
				recordedCounts: { ...EMPTY_COUNTS, files: 0, practiceItemPairs: 0 },
				practices: [],
				withheldReasons: [],
				notReviewedReasons: [],
			},
		),
		problems: list([]),
		files: list([]),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "This review recorded no problems" }),
		).toBeVisible();
		await expect(canvas.queryByText("Not counted")).not.toBeInTheDocument();
	},
});

export const Queued = meta.story({
	args: {
		state: loaded(QUEUED_REVIEW, reviewReport(QUEUED_REVIEW)),
		problems: list([]),
		files: list([]),
	},
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button", { name: "Export SARIF" });
		await expectGenuinelyDisabled(button);
		await expect(button).toHaveAccessibleDescription(
			"SARIF export is available when the review has ended.",
		);
	},
});

export const Running = meta.story({
	args: { state: loaded(RUNNING_REVIEW, RUNNING_REPORT) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"2 practice and file pairs finished so far. The total is known once every file is listed.",
			),
		).toBeVisible();
		await expect(canvas.queryByText(/%/u)).not.toBeInTheDocument();
	},
});

export const Partial = meta.story({
	args: { state: loaded(PARTIAL_REVIEW, PARTIAL_REPORT) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"These counts cover only the work it reached. The review’s budget was used up.",
			),
		).toBeVisible();
		await expect(canvas.getByText("Not comparable")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Export SARIF" })).toBeEnabled();
	},
});

const metPairCounts = { ...EMPTY_COUNTS, files: 1, practiceItemPairs: 1, reviewed: 1, met: 1 };
const withheldPairCounts = { ...EMPTY_COUNTS, files: 1, practiceItemPairs: 1, withheld: 1 };
const partialWithheldReview = repositoryReview({
	...PARTIAL_REVIEW,
	stopReason: "RESULT_WITHHELD",
	counts: { ...EMPTY_COUNTS, files: 1, practiceItemPairs: 2, reviewed: 1, met: 1, withheld: 1 },
});
const partialWithheldReport = reviewReport(partialWithheldReview, {
	comparison: "FIRST_SCAN",
	problemChanges: { new: 0, unchanged: 0, updated: 0, absent: 0 },
	withheldReasons: [{ reason: "MODEL_UNAVAILABLE", description: "model unavailable", count: 1 }],
	notReviewedReasons: [],
	removalGuard: { state: "NOT_NEEDED", previousFiles: 0, wouldRemove: 0 },
});
partialWithheldReport.practices = partialWithheldReport.practices.map((practice) => ({
	...practice,
	counts: practice.practiceSlug === "error-handling" ? metPairCounts : withheldPairCounts,
	comparison: "FIRST_SCAN",
	listingComplete: true,
	status: "DONE",
	reason: null,
}));

/**
 * A partial review that covered every file and withheld some results, with no problem recorded. The
 * note and the Problems tab name what its results cover; neither says the review stopped.
 */
export const PartialWithheldNoProblems = meta.story({
	args: {
		state: loaded(partialWithheldReview, partialWithheldReport),
		problems: list([]),
		files: list([
			{
				...JUDGED_ENTRY,
				sourceReviewId: partialWithheldReview.id,
				outcome: "MET",
				severity: null,
				summary: null,
				problemCount: 0,
			},
			{
				...WITHHELD_ENTRY,
				item: JUDGED_ENTRY.item,
				itemVersion: JUDGED_ENTRY.itemVersion,
				practiceSlug: "comment-quality",
				practiceName: "Comments explain why",
			},
		]),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"These counts cover only the work it reached. Its candidate results were withheld.",
			),
		).toBeVisible();
		await expect(
			canvas.getByRole("heading", { name: "No problems recorded in the work it reached" }),
		).toBeVisible();
		await expect(canvas.queryByText("This review recorded no problems")).not.toBeInTheDocument();
	},
});

export const Cancelled = meta.story({
	args: { state: loaded(CANCELLED_REVIEW, CANCELLED_REPORT), problems: list([]), files: list([]) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Started by Scheduled")).toBeVisible();
		await expect(canvas.getByText(/A workspace admin cancelled it\./u)).toBeVisible();
	},
});

/**
 * A first review that failed while listing the repository. Every statement on the page must hold for
 * a review that covered nothing: one error explains it, and no tab or figure reads as a clean result.
 */
export const Failed = meta.story({
	args: { state: loaded(FAILED_REVIEW, FAILED_REPORT), problems: list([]), files: list([]) },
	play: async ({ canvas, userEvent }) => {
		const alerts = canvas.getAllByRole("alert");
		await expect(alerts).toHaveLength(1);
		await expect(alerts[0]).toHaveTextContent(
			"Review failedThe review stopped before checking any files. Listing the repository’s files failed. No conclusions can be drawn about the code. Request another review.",
		);
		await expect(canvas.queryByText("Not comparable")).not.toBeInTheDocument();
		await expect(canvas.queryByText("Listing incomplete")).not.toBeInTheDocument();
		await expect(canvas.queryByText(/Not known yet/u)).not.toBeInTheDocument();
		await expect(
			canvas.getByRole("heading", { name: "No problems recorded in the work it reached" }),
		).toBeVisible();
		await expect(canvas.queryByText("This review recorded no problems")).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("tab", { name: "Files" }));
		await expect(canvas.getByRole("heading", { name: "No files were listed" })).toBeVisible();
		await userEvent.click(canvas.getByRole("tab", { name: "Practices" }));
		await expect(
			canvas.getByRole("heading", { name: "This review reached no practice" }),
		).toBeVisible();
	},
});

export const FirstBaseline = meta.story({
	args: {
		state: loaded(COMPLETE_REVIEW, FIRST_BASELINE_REPORT),
		problems: list(PROBLEM_ENTRIES.slice(0, 1)),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("First review")).toBeVisible();
		await expect(canvas.getByRole("radio", { name: "New (3)" })).toBeVisible();
	},
});

export const MethodChanged = meta.story({
	args: {
		state: loaded(COMPLETE_REVIEW, METHOD_CHANGED_REPORT),
		problems: list(PROBLEM_ENTRIES.slice(0, 1).map((entry) => ({ ...entry, baselineState: null }))),
	},
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<ReviewReportPage
					{...args}
					state={updated ? args.state : loaded(COMPLETE_REVIEW, COMPLETE_REPORT)}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expectAlertUpdate(canvas, /The review method changed/u, async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(
			canvas.getByText(
				"The review method changed. This review can’t show which problems were fixed.",
			),
		).toBeVisible();
		await expect(canvas.queryByText("Now met")).not.toBeInTheDocument();
	},
});

export const SuspectListing = meta.story({
	args: { state: loaded(COMPLETE_REVIEW, SUSPECT_LISTING_REPORT) },
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<ReviewReportPage
					{...args}
					state={updated ? args.state : loaded(COMPLETE_REVIEW, COMPLETE_REPORT)}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expectAlertUpdate(canvas, "Listing not trusted", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(canvas.getByText("Listing not trusted")).toBeVisible();
		await expect(canvas.getByText(/12 of 40 earlier files were missing\./u)).toBeVisible();
	},
});

export const WithheldNoProblems = meta.story({
	args: {
		state: loaded(COMPLETE_REVIEW, WITHHELD_NO_PROBLEMS_REPORT),
		problems: list([]),
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("region", { name: "Why practice and file pairs were withheld" }),
		).toHaveTextContent("2 · This practice could not run because no review model was available.");
		await expect(canvas.queryByText(/SOMETHING_NEW/u)).not.toBeInTheDocument();
		await expect(
			canvas.getByText(
				"That doesn’t mean every practice is met: 4 practice and file pairs have no result in this review.",
			),
		).toBeVisible();
	},
});

export const ExcludedFiles = meta.story({
	args: {
		state: loaded(
			COMPLETE_REVIEW,
			reviewReport(COMPLETE_REVIEW, {
				exclusions: [
					{ itemId: "901", path: "assets/video.mp4", reason: "BINARY_FILE", sizeBytes: 4_200_000 },
					{ itemId: "902", path: "assets/logo.png", reason: "BINARY_FILE", sizeBytes: 18_000 },
					{ itemId: "903", path: "data/dump.json", reason: "FILE_TOO_LARGE", sizeBytes: 3_100_000 },
				],
			}),
		),
	},
	play: async ({ canvas }) => {
		const region = canvas.getByRole("region", { name: "Files not eligible for review" });
		await expect(region).toHaveTextContent("1 · Larger than the 2 MiB a review can read");
		await expect(region).toHaveTextContent("2 · Binary files, so no practice reviews them.");
	},
});

/** Hephaestus last recorded the repository as not public, so SARIF export is disabled and says why (ADR 0125 decision 7). */
export const NotPublic = meta.story({
	args: {
		state: loaded(COMPLETE_REVIEW, {
			...COMPLETE_REPORT,
			availability: { ...COMPLETE_REPORT.availability, repositoryVisibility: "NOT_PUBLIC" },
		}),
	},
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button", { name: "Export SARIF" });
		await expectGenuinelyDisabled(button);
		await expect(button).toHaveAccessibleDescription(
			"SARIF export covers only repositories that are public on GitHub or GitLab. Hephaestus last recorded this repository as not public.",
		);
	},
});

/** No recent sync confirmed the repository public, so SARIF export is disabled and says so. */
export const VisibilityUnconfirmed = meta.story({
	args: {
		state: loaded(COMPLETE_REVIEW, {
			...COMPLETE_REPORT,
			availability: { ...COMPLETE_REPORT.availability, repositoryVisibility: "UNCONFIRMED" },
		}),
	},
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button", { name: "Export SARIF" });
		await expectGenuinelyDisabled(button);
		await expect(button).toHaveAccessibleDescription(
			"SARIF export covers only repositories that are public on GitHub or GitLab. Hephaestus hasn’t confirmed recently that this repository is public.",
		);
	},
});

export const Expired = meta.story({
	args: {
		state: loaded(COMPLETE_REVIEW, {
			...COMPLETE_REPORT,
			availability: { ...COMPLETE_REPORT.availability, expired: true, expiredProofPairs: 4 },
		}),
		problems: { status: "error", pending: false, error: { status: 410 }, onRetry: fn() },
		files: { status: "error", pending: false, error: { status: 410 }, onRetry: fn() },
	},
	render: (args) => (
		<ApplyAlertUpdate>
			{(updated) => (
				<ReviewReportPage
					{...args}
					state={updated ? args.state : loaded(COMPLETE_REVIEW, COMPLETE_REPORT)}
				/>
			)}
		</ApplyAlertUpdate>
	),
	play: async ({ canvas, userEvent }) => {
		await expectAlertUpdate(canvas, "Details no longer kept", async () =>
			userEvent.click(canvas.getByRole("button", { name: "Apply update" })),
		);
		await expect(canvas.getByText("Details no longer kept")).toBeVisible();
		await expect(
			canvas.getByText(
				"The retention period for file lists, problem lists and the SARIF export has ended. The counts are still available.",
			),
		).toBeVisible();
		await expect(canvas.getByRole("region", { name: "Counts" })).toBeVisible();
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Export SARIF" }));
	},
});

export const Exporting = meta.story({
	args: { exportSarif: { pending: true, onRun: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Exporting SARIF…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const ExportFailed = meta.story({
	args: {
		exportSarif: {
			pending: false,
			error: { status: 410, detail: "This review’s details are past their retention." },
			onRun: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Couldn’t export the SARIF file")).toBeVisible();
		await expect(canvas.getByText("This review’s details are past their retention.")).toBeVisible();
		await expect(canvas.getByRole("region", { name: "Counts" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Export SARIF" })).toBeEnabled();
	},
});

export const FilesTab = meta.story({
	args: { tab: "files" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Files and practices" })).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Loading report")).toHaveClass("sr-only");
		await expect(canvas.getByRole("heading", { name: "Review report", level: 1 })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Back to the review" })).toBeVisible();
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: { state: { pending: false, status: "error", error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("Couldn’t load this report")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});

export const NotFound = meta.story({
	args: { state: { pending: false, status: "error", error: { status: 404 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not find this report")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Retry" })).not.toBeInTheDocument();
		await expect(canvas.getByRole("link", { name: "Back to the review" })).toBeVisible();
	},
});

export const Reflow = meta.story({
	args: {
		state: loaded(
			COMPLETE_REVIEW,
			reviewReport(COMPLETE_REVIEW, {
				ref: "feature/compare_practice_versions_across_all_workspace_repositories",
			}),
		),
	},
	play: async () => {
		await expectNoPageOverflow();
		await expectTablesScrollInPlace();
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});

export const RefreshFailed = meta.story({
	args: {
		state: {
			...loaded(COMPLETE_REVIEW, COMPLETE_REPORT),
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "ls1intum/hephaestus" })).toBeVisible();
		await expect(canvas.getByRole("table", { name: "Problems in this review" })).toBeVisible();
		await expect(canvas.getByText("The report may be out of date")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

/** A board review shows where it stands, and nothing of its content. */
export const BoardReview = meta.story({
	args: { state: { status: "withheld", review: withheldReview(COMPLETE_REVIEW, "HIDDEN") } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Captured board" })).toBeVisible();
		await expect(canvas.getByText(WITHHELD_CONTENT.HIDDEN)).toBeVisible();
		await expect(canvas.getByText("Started by Requested")).toBeVisible();
		// Its time is its UTC day (ADR 0125 decision 14).
		await expect(canvas.getByTitle(UTC_DAY_TITLE)).toHaveTextContent(
			formatCalendarDate(utcDayOf(COMPLETE_REVIEW.createdAt)),
		);
		await expect(canvas.queryByText(/Ada Lovelace/u)).not.toBeInTheDocument();
		await expect(canvas.queryByText(/4f2a9c1/u)).not.toBeInTheDocument();
		await expect(canvas.queryByRole("button", { name: "Export SARIF" })).not.toBeInTheDocument();
		await expect(canvas.queryByRole("tab", { name: "Problems" })).not.toBeInTheDocument();
	},
});
