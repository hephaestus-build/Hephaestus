import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ScanReportProblem } from "@/api/types.gen";
import { withStandardPage } from "@/stories/decorators";
import { expectTablePlaceholders } from "@/stories/loading-more";
import { expectNoPageOverflow, expectTablesScrollInPlace } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";

import { fileRef, PROBLEM_ENTRIES } from "./fixtures";
import { ReportProblemTable } from "./ReportProblemTable";

function citedFrom(
	entry: ScanReportProblem,
	citation: Partial<ScanReportProblem["problem"]["citations"][number]>,
): ScanReportProblem {
	return {
		...entry,
		problem: {
			...entry.problem,
			citations: entry.problem.citations.map((cited) => ({ ...cited, ...citation })),
		},
	};
}

// A repository review cites the file from the repository tree, as the source catalog declares.
const TREE_ENTRIES = PROBLEM_ENTRIES.map((entry) =>
	citedFrom(entry, { sourceKind: "scm.repository.tree" }),
);

const ready = (rows = TREE_ENTRIES) => ({
	status: "ready" as const,
	rows,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
});

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: ReportProblemTable,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "aet",
		state: ready(),
		filter: undefined,
		onFilterChange: fn(),
		changes: { new: 1, unchanged: 1, updated: 1, absent: 2 },
		pairsWithoutResult: 0,
		progress: "complete",
	},
	argTypes: { state: { control: false }, changes: { control: false } },
	render: (args) => (
		<StatefulPatch initial={{ filter: args.filter }}>
			{(value, patch) => (
				<ReportProblemTable
					{...args}
					filter={value.filter}
					onFilterChange={(filter) => {
						patch({ filter });
						args.onFilterChange(filter);
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const summary = canvas.getByText("A failed upload is logged and then ignored.");
		await expect(summary.scrollWidth).toBeLessThanOrEqual(summary.clientWidth);
		await expectNoPageOverflow();
		await expectTablesScrollInPlace();
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const table = canvas.getByRole("table", { name: "Problems in this review" });
		await expect(within(table).getByText("New")).toBeVisible();
		await expect(within(table).getByText("Unchanged")).toBeVisible();
		await expect(within(table).getByText("Updated")).toBeVisible();
		await expect(within(table).getByText("Absent")).toBeVisible();
		await expect(within(table).getAllByText("Now met")).toHaveLength(1);
		await expect(within(table).getByText(/That alone does not prove a fix\./u)).toBeVisible();
		await expect(within(table).getAllByText("server/src/ScanService.java:42–48")[0]).toBeVisible();

		// Each row opens its problem over Practice reviews.
		const open = within(table).getByRole("link", {
			name: "Open problem A failed upload is logged and then ignored., server/src/ScanService.java:42–48, Errors are handled where they occur",
		});
		await expect(open).toHaveAttribute(
			"href",
			"/w/aet/admin/practices/reviews/problems?detail=problem:p-1",
		);
		await expect(within(table).getAllByRole("link", { name: /^Open problem /u })).toHaveLength(5);

		await userEvent.click(canvas.getByRole("radio", { name: "Absent (2)" }));
		await expect(args.onFilterChange).toHaveBeenCalledWith("ABSENT");
	},
});

const [first] = TREE_ENTRIES;
if (first === undefined) {
	throw new globalThis.Error("The scan fixtures must contain a problem");
}

export const RecordedPassage = meta.story({
	args: {
		state: ready([
			citedFrom(first, { quote: "log.warn(error);", endLine: 42 }),
			citedFrom(
				{
					...first,
					item: fileRef("902", "server/src/Retired.java", new Date("2025-01-01")),
					problem: { ...first.problem, id: "removed" },
				},
				{ quote: "retired();", path: "server/src/Retired.java" },
			),
		]),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("log.warn(error);")).toBeVisible();
		await expect(canvas.queryByText("retired();")).not.toBeInTheDocument();
		await expectNoPageOverflow();
	},
});

/**
 * A code citation without a path of its own stands in the reviewed file and keeps its real lines; a
 * citation into captured input names only the scanned file, with no file or line of that capture.
 */
export const WhereEachProblemSits = meta.story({
	args: {
		state: ready([
			citedFrom(first, { path: null }),
			citedFrom(
				{ ...first, problem: { ...first.problem, id: "p-object" } },
				{
					sourceKind: "hephaestus.result-history",
					path: "context/result_history.json",
					startLine: 7,
					endLine: 7,
				},
			),
		]),
	},
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "Problems in this review" });
		await expect(within(table).getByText("server/src/ScanService.java:42–48")).toBeVisible();
		await expect(within(table).getByText("server/src/ScanService.java")).toBeVisible();
		await expect(within(table).queryByText(/result_history\.json/u)).not.toBeInTheDocument();
		await expect(within(table).queryByText(/ScanService\.java:7/u)).not.toBeInTheDocument();
	},
});

export const NoMatches = meta.story({
	args: { state: ready([]), filter: "UPDATED" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "No problems match this filter" }),
		).toBeVisible();
	},
});

// Withheld pairs prevent a review with no problems from claiming that all practices were met.
export const NoProblemsWithWithholding = meta.story({
	args: {
		state: ready([]),
		changes: { new: 0, unchanged: 0, updated: 0, absent: 0 },
		pairsWithoutResult: 4,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "This review recorded no problems" }),
		).toBeVisible();
		await expect(
			canvas.getByText(
				"That does not mean every practice is met: 4 practice and file pairs have no observation in this review.",
			),
		).toBeVisible();
	},
});

/**
 * A review that failed, was cancelled or ended partial, with no problem recorded. It covers only the work
 * it reached, which may be none or every file with some results withheld, so the state claims neither a
 * stop nor a clean result.
 */
export const NoProblemsInTheWorkItReached = meta.story({
	args: {
		state: ready([]),
		changes: { new: 0, unchanged: 0, updated: 0, absent: 0 },
		progress: "stopped",
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "No problems recorded in the work it reached" }),
		).toBeVisible();
		await expect(
			canvas.getByText(
				"Its observations cover only the work it reached, so this does not show that the code is clean.",
			),
		).toBeVisible();
		await expect(canvas.queryByText("This review recorded no problems")).not.toBeInTheDocument();
	},
});

export const NoProblemsYet = meta.story({
	args: {
		state: ready([]),
		changes: { new: 0, unchanged: 0, updated: 0, absent: 0 },
		progress: "active",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No problems recorded yet" })).toBeVisible();
	},
});

export const NotCompared = meta.story({
	args: {
		state: ready(PROBLEM_ENTRIES.slice(0, 2).map((entry) => ({ ...entry, baselineState: null }))),
		changes: { new: 0, unchanged: 0, updated: 0, absent: 0 },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Not compared")).toHaveLength(2);
		await expect(canvas.queryByText("Now met")).not.toBeInTheDocument();
	},
});

/** The next page's placeholder rows continue the table in its own columns while it is busy. */
export const LoadingMore = meta.story({
	args: { state: { ...ready(), hasMore: true, isLoadingMore: true } },
	play: async ({ canvas }) => {
		await expectTablePlaceholders(canvas.getByRole("table", { name: "Problems in this review" }));
		await expect(canvas.getByRole("button", { name: "Loading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Problems in this review" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const Error = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the problems")).toBeVisible();
	},
});

export const RetryPending = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Retrying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
