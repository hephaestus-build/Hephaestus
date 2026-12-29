import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { expectTablePlaceholders } from "@/stories/loading-more";
import { StatefulPatch } from "@/stories/stateful";

import { ITEM_ENTRIES, LISTED_ENTRY, REPOSITORY_ENTRY, WITHHELD_ENTRY } from "./fixtures";
import { ReportFileTable } from "./ReportFileTable";

const ready = (rows = ITEM_ENTRIES, hasMore = false) => ({
	status: "ready" as const,
	rows,
	hasMore,
	isLoadingMore: false,
	onLoadMore: fn(),
});

const meta = preview.meta({
	parameters: { layout: "fullscreen" },
	component: ReportFileTable,
	decorators: [withStandardPage],
	args: {
		workspaceSlug: "aet",
		state: ready(),
		filter: undefined,
		onFilterChange: fn(),
		progress: "complete",
	},
	argTypes: { state: { control: false } },
	render: (args) => (
		<StatefulPatch initial={{ filter: args.filter }}>
			{(value, patch) => (
				<ReportFileTable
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

export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const rows = canvas.getAllByRole("row").slice(1);
		const [judged, reused, withheld, notReviewed, removed] = rows;
		if (!judged || !reused || !withheld || !notReviewed || !removed) {
			return;
		}
		await expect(within(judged).getByText("Not met")).toBeVisible();
		await expect(within(judged).getByText("2 problems")).toBeVisible();
		await expect(within(reused).getByText(/Reused from a review on/u)).toBeVisible();
		await expect(
			within(withheld).getByText(
				"This practice could not run because no review model was available.",
			),
		).toBeVisible();
		await expect(withheld).not.toHaveTextContent("MODEL_UNAVAILABLE");
		await expect(
			within(notReviewed).getByText("The review ended before this file was reviewed."),
		).toBeVisible();
		await expect(
			within(notReviewed).getByText(/Earlier evidence, not from this review/u),
		).toBeVisible();
		await expect(within(removed).getByText("Removed")).toBeVisible();

		// A row with this review's result opens it over Practice reviews; earlier evidence opens nothing.
		await expect(
			within(judged).getByRole("link", {
				name: "Open observation server/src/ScanService.java, Errors are handled where they occur",
			}),
		).toHaveAttribute("href", "/w/aet/admin/practices/reviews/results?detail=result:r-1");
		await expect(within(reused).getByRole("link", { name: /^Open observation /u })).toHaveAttribute(
			"href",
			"/w/aet/admin/practices/reviews/results?detail=result:r-2",
		);
		await expect(within(withheld).queryByRole("link")).not.toBeInTheDocument();
		await expect(within(notReviewed).queryByRole("link")).not.toBeInTheDocument();

		await userEvent.click(canvas.getByRole("radio", { name: "Withheld" }));
		await expect(args.onFilterChange).toHaveBeenCalledWith("WITHHELD");
		await expect(canvas.getByRole("radio", { name: "Withheld" })).toHaveAttribute(
			"aria-checked",
			"true",
		);
	},
});

export const Waiting = meta.story({
	args: { state: ready([LISTED_ENTRY, WITHHELD_ENTRY], true) },
	play: async ({ canvas }) => {
		const [listed] = canvas.getAllByRole("row").slice(1);
		if (listed) {
			await expect(within(listed).getByText("Waiting")).toBeVisible();
			await expect(within(listed).getByText("Not reviewed yet.")).toBeVisible();
		}
		await expect(canvas.getByRole("button", { name: "Show more files" })).toBeVisible();
	},
});

/** The next page's placeholder rows continue the table in its own columns while it is busy. */
export const LoadingMore = meta.story({
	args: { state: { ...ready(ITEM_ENTRIES, true), isLoadingMore: true } },
	play: async ({ canvas }) => {
		await expectTablePlaceholders(canvas.getByRole("table", { name: "Files and practices" }));
		await expect(canvas.getByRole("button", { name: "Loading…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const LoadMoreFailed = meta.story({
	args: {
		state: { ...ready([LISTED_ENTRY, WITHHELD_ENTRY], true), loadMoreError: { status: 500 } },
	},
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByText("We could not load more files")).toBeVisible();
		await expect(canvas.getAllByRole("row")).toHaveLength(3);
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status === "ready") {
			await expect(args.state.onLoadMore).toHaveBeenCalledOnce();
		}
	},
});

export const NoFilesYet = meta.story({
	args: { state: ready([]), progress: "active" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No files listed yet" })).toBeVisible();
		await expect(canvas.queryByRole("table")).not.toBeInTheDocument();
	},
});

/** A review that failed while listing: the empty list is not a repository without files. */
export const NoFilesBeforeTheScanStopped = meta.story({
	args: { state: ready([]), progress: "stopped" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No files were listed" })).toBeVisible();
		await expect(
			canvas.getByText("The review stopped before it could list the repository’s files."),
		).toBeVisible();
		await expect(canvas.queryByText(/yet/u)).not.toBeInTheDocument();
	},
});

export const NoMatches = meta.story({
	args: { state: ready([]), filter: "NOT_REVIEWED" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No files match this filter" })).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Files and practices" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

export const Error = meta.story({
	args: { state: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the files")).toBeVisible();
		await expect(canvas.queryByRole("table")).not.toBeInTheDocument();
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

/** A practice about the repository itself has one row, which names the repository in place of a file. */
export const RepositoryItself = meta.story({
	args: { state: ready([REPOSITORY_ENTRY, ...ITEM_ENTRIES]) },
	play: async ({ canvas }) => {
		const row = within(canvas.getByRole("row", { name: /The repository states its license/u }));
		await expect(row.getByText("Repository ls1intum/hephaestus")).toBeVisible();
		await expect(
			row.getByRole("link", {
				name: "Open observation Repository ls1intum/hephaestus, The repository states its license",
			}),
		).toBeVisible();
	},
});
