import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { STORY_GROUPS, STORY_PRACTICES } from "./story-scope-fixtures";

import type { ReviewCheck } from "@/api/types.gen";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";
import { withStandardPage, withWidePage } from "@/stories/decorators";
import { expectPlaceholderRows } from "@/stories/loading-more";
import { loadedList, narrowedList } from "@/stories/paged-list";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";

import { manyResults, reviewChecks, selects } from "@/mocks/fixtures/review-records";
import { ChecksListPage } from "./ChecksListPage";
import { type ChecksSearch, checksQuery, REVIEW_PAGE_SIZE } from "./review-search";

const loadMoreResults = fn();

const pool = loadedList<ReviewCheck>;

// Stories filter supplied rows locally because presentational components must not install network handlers.
const SEVERITY_RANK: Record<string, number> = { CRITICAL: 0, MAJOR: 1, MINOR: 2, TRIVIAL: 3 };

function actionabilityKey(check: ReviewCheck): number {
	if (check.outcome === "NOT_MET") {
		return SEVERITY_RANK[check.severity ?? ""] ?? 4;
	}
	return check.outcome === "MET" ? 10 : 20;
}

function inServerOrder(
	list: PagedListState<ReviewCheck>,
	search: ChecksSearch,
): PagedListState<ReviewCheck> {
	if (list.status !== "ready" || search.order !== "ACTIONABILITY") {
		return list;
	}
	const rows = [...list.rows].sort(
		(a, b) =>
			actionabilityKey(a) - actionabilityKey(b) || b.recordedAt.getTime() - a.recordedAt.getTime(),
	);
	return { ...list, rows };
}

function resultPage(
	list: PagedListState<ReviewCheck>,
	search: ChecksSearch,
): PagedListState<ReviewCheck> {
	const query = checksQuery(search, REVIEW_PAGE_SIZE);
	return narrowedList(
		inServerOrder(list, search),
		(row) =>
			(!query.from || row.recordedAt >= new Date(query.from)) &&
			(!query.to || row.recordedAt < new Date(query.to)) &&
			selects(search.practiceSlug, row.practiceSlug) &&
			selects(query.severity, row.severity) &&
			selects(query.outcome, row.outcome) &&
			(query.reviewId === undefined || row.reviewId === query.reviewId),
		REVIEW_PAGE_SIZE,
	);
}

const meta = preview.meta({
	component: ChecksListPage,
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320, 768, 1440] },
	},
	decorators: [withWidePage, withStandardPage],
	tags: ["page"],
	args: {
		search: {
			outcome: undefined,
			severity: undefined,
		},
		onSearchChange: fn(),
		checks: pool(reviewChecks),
		groups: STORY_GROUPS,
		practices: STORY_PRACTICES,
	},
	render: (args) => (
		<StatefulPatch initial={args.search}>
			{(search, onSearchChange) => (
				<ChecksListPage
					{...args}
					search={search}
					onSearchChange={(patch) => {
						args.onSearchChange(patch);
						onSearchChange(patch);
					}}
					checks={resultPage(args.checks, search)}
				/>
			)}
		</StatefulPatch>
	),
});

// Close each multi-select before opening the next; multiple open listboxes make role queries ambiguous.
async function pickFacet(
	canvas: StoryContext["canvas"],
	userEvent: { click: (element: Element) => Promise<void> },
	facet: string,
	option: RegExp,
) {
	const trigger = canvas.getByRole("combobox", { name: facet });
	await userEvent.click(trigger);
	const listbox = await screen.findByRole("listbox", { name: `${facet} options` });
	await userEvent.click(await within(listbox).findByRole("option", { name: option }));
	await userEvent.click(trigger);
}

export const Default = meta.story({
	play: async ({ canvas }) => {
		await canvas.findByText("16 checks.");
		for (const name of ["Group", "Practice", "Outcome", "Severity"]) {
			canvas.getByRole("combobox", { name });
		}
		await expect(canvas.queryByRole("button", { name: /More filters/u })).toBeNull();
		canvas.getByRole("button", { name: "Recorded" });
		canvas.getByText("The controller delegates before it does anything else");
		canvas.getByText("The thread ends without naming what was chosen");
		canvas.getByText("The runbook opens with the one step that cannot be undone");
		// A staff list names no developer (ADR 0125): no Developer column, no filter by person.
		await expect(canvas.queryByRole("button", { name: "Developer" })).toBeNull();
		await expect(canvas.queryAllByRole("columnheader", { name: "Developer" })).toHaveLength(0);
		await expect(canvas.queryByText("Unavailable developer")).toBeNull();
	},
});

export const NarrowedToTheSelectedResult = meta.story({
	args: {
		search: {
			outcome: undefined,
			severity: undefined,
			reviewId: "11111111-1111-1111-1111-111111111111",
			checkId: "66666666-6666-6666-6666-666666666666",
		},
	},
	parameters: {
		router: {
			initialUrl:
				"/?reviewId=11111111-1111-1111-1111-111111111111&checkId=66666666-6666-6666-6666-666666666666",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /^Select/u })).not.toBeInTheDocument();
		await expect(
			within(canvas.getByRole("table", { name: "Checks" }))
				.getAllByRole("row")
				.filter((row) => within(row).queryAllByRole("cell").length > 0),
		).toHaveLength(4);
	},
});

export const FilteredToNothing = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("16 checks.");
		await pickFacet(canvas, userEvent, "Severity", /Major/u);
		await canvas.findByText("3 checks match your filters.");
		await expect(canvas.queryByText(/leaks the ledger’s table name/u)).not.toBeInTheDocument();
		await pickFacet(canvas, userEvent, "Outcome", /Met/u);
		await canvas.findByText("No checks match these filters");
		canvas.getByRole("button", { name: "Clear" });
		await userEvent.click(canvas.getByRole("button", { name: "Clear all filters" }));
		await canvas.findByText("16 checks.");
	},
});

// The server owns actionability order; this control only changes the requested sort.
export const SortByActionability = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ args, canvas, userEvent }) => {
		await canvas.findByText("16 checks.");
		await userEvent.click(canvas.getByRole("combobox", { name: /Sort/u }));
		await userEvent.click(await screen.findByRole("option", { name: "Most actionable first" }));
		await expect(args.onSearchChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ order: "ACTIONABILITY" }),
		);
		const table = canvas.getByRole("table", { name: "Checks" });
		await waitFor(async () =>
			expect(
				[...table.querySelectorAll("th[scope=rowgroup]")].map((heading) => heading.textContent),
			).toContain("Met"),
		);
		const headings = [...table.querySelectorAll("th[scope=rowgroup]")].map(
			(heading) => heading.textContent,
		);
		await expect(headings.slice(0, 5)).toStrictEqual([
			"Not met · Critical",
			"Not met · Major",
			"Not met · Minor",
			"Not met · Trivial",
			"Met",
		]);
		await expect(new Set(headings).size).toBe(headings.length);
		await expect(table.querySelectorAll("tbody")).toHaveLength(headings.length);
	},
});

// Narrow facet controls collapse labels to counts; applied-value pills must retain the selected names.
export const MobileAppliedFilters = meta.story({
	parameters: {
		chromatic: { viewports: [320] },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("16 checks.");
		await pickFacet(canvas, userEvent, "Severity", /Major/u);
		await canvas.findByText("3 checks match your filters.");
		await canvas.findByTitle("Severity: Major");
		await userEvent.click(canvas.getByLabelText("Clear severity filter (Major)"));
		await canvas.findByText("16 checks.");
		await expectNoPageOverflow();
	},
});

export const PickADateRange = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("16 checks.");
		await userEvent.click(canvas.getByRole("button", { name: "Recorded" }));
		const dialog = await screen.findByRole("dialog");
		// The facet disables days after today, so the range comes from last month, which is all in the past.
		await userEvent.click(within(dialog).getByRole("button", { name: "Previous month" }));
		const grid = await within(dialog).findByRole("grid");
		const days = within(grid)
			.getAllByRole("gridcell")
			.filter((day) => day.dataset.outside === undefined && day.dataset.disabled === undefined);
		const [rangeStart, rangeEnd] = [days[4], days[10]];
		if (!rangeStart || !rangeEnd) {
			throw new Error("The month grid rendered too few days");
		}
		const [startDay, endDay] = [rangeStart.textContent.trim(), rangeEnd.textContent.trim()];
		await userEvent.click(rangeStart);
		await userEvent.click(rangeEnd);
		// The first pick alone already applies a one-day range, so the label must name both picked days.
		await canvas.findByRole("button", {
			name: new RegExp(`^Recorded: ${startDay} \\S+ – ${endDay} \\S+`, "u"),
		});
		// The rows are all recent, so a range last month filters every one of them out. A list that ignored the
		// dates would say "16 checks match your filters."
		await canvas.findByText("0 checks match your filters.");
	},
});

export const LoadsMoreAtTheEnd = meta.story({
	args: { checks: pool(manyResults(64), { onLoadMore: loadMoreResults }) },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		await canvas.findByText("64 checks.");
		const more = canvas.getByRole("button", { name: "Show more checks" });
		more.scrollIntoView();
		await waitFor(async () => expect(loadMoreResults).toHaveBeenCalled());
	},
});

/**
 * The filters changed and the list for them is on its way. The earlier rows stay, marked stale, so
 * the row that gave the command keeps the focus. The count of the new list is not known yet.
 */
export const ReadingAgain = meta.story({
	args: { checks: pool(reviewChecks, { isStale: true }) },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "Checks" });
		await expect(table.closest('[aria-busy="true"]')).toHaveAttribute("data-stale", "true");
		await expect(within(table).getAllByRole("row").length).toBeGreaterThan(1);
		// The count belongs to the earlier filters, so it waits for the new list.
		await expect(canvas.queryByText(/^\d+ checks?\b/u)).toBeNull();
	},
});

/** The next page's placeholder rows continue the table in its own columns while it is busy. */
export const LoadingMore = meta.story({
	args: { checks: pool(reviewChecks, { hasMore: true, isLoadingMore: true }) },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, canvasElement }) => {
		await expectPlaceholderRows(canvasElement, canvas.getByRole("table", { name: "Checks" }));
	},
});

/** Ranked by actionability, the rows sit under ranks, and the placeholders still follow the last. */
export const LoadingMoreByActionability = meta.story({
	args: {
		search: { outcome: undefined, severity: undefined, order: "ACTIONABILITY" },
		checks: pool(reviewChecks, { hasMore: true, isLoadingMore: true }),
	},
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, canvasElement }) => {
		await expectPlaceholderRows(canvasElement, canvas.getByRole("table", { name: "Checks" }));
	},
});

export const LoadFailed = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	args: {
		checks: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await canvas.findByText("We could not load checks");
	},
});

export const Loading = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	args: { checks: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("table", { name: "Checks" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

// An empty staff list says nothing about whether a personal review recorded a check.
export const NoResultsListed = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	args: { checks: pool([]) },
	play: async ({ canvas }) => {
		await canvas.findByText("No checks listed");
		await expect(canvas.getByText(/Personal reviews stay off this list/u)).toBeVisible();
	},
});

export const RefreshFailed = meta.story({
	args: {
		checks: loadedList(reviewChecks, {
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: fn() },
		}),
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("We could not refresh checks")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});
