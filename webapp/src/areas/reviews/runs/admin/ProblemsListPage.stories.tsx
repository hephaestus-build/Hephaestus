import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { STORY_GROUPS, STORY_PRACTICES } from "./story-scope-fixtures";

import { withStandardPage, withWidePage } from "@/stories/decorators";
import { expectPlaceholderRows } from "@/stories/loading-more";
import { loadedList } from "@/stories/paged-list";
import { StatefulPatch } from "@/stories/stateful";

import { reviewProblems } from "@/mocks/fixtures/review-records";
import { ProblemsListPage } from "./ProblemsListPage";

const meta = preview.meta({
	component: ProblemsListPage,
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320, 768, 1440] },
	},
	decorators: [withWidePage, withStandardPage],
	tags: ["page"],
	args: {
		search: { severity: undefined },
		onSearchChange: fn(),
		problems: loadedList(reviewProblems),
		groups: STORY_GROUPS,
		practices: STORY_PRACTICES,
	},
	render: (args) => (
		<StatefulPatch initial={args.search}>
			{(search, onSearchChange) => (
				<ProblemsListPage
					{...args}
					search={search}
					onSearchChange={(patch) => {
						args.onSearchChange(patch);
						onSearchChange(patch);
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await canvas.findByText(`${reviewProblems.length} problems.`);
		for (const name of ["Group", "Practice", "Severity"]) {
			canvas.getByRole("combobox", { name });
		}
		canvas.getByRole("button", { name: "Recorded" });
	},
});

/** A staff list names no developer (ADR 0125): no Developer column, no filter by person. */
export const NamesNoDeveloper = meta.story({
	play: async ({ canvas }) => {
		await canvas.findByText(`${reviewProblems.length} problems.`);
		await expect(canvas.queryByRole("button", { name: "Developer" })).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Disagreement" })).toBeNull();
		await expect(canvas.queryAllByRole("columnheader", { name: "Developer" })).toHaveLength(0);
		await expect(canvas.queryByText("Unavailable developer")).toBeNull();
	},
});

export const FilterToOneSeverity = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("combobox", { name: "Severity" });
		await userEvent.click(trigger);
		const listbox = await screen.findByRole("listbox", { name: "Severity options" });
		await userEvent.click(await within(listbox).findByRole("option", { name: /Major/u }));
		await userEvent.click(trigger);
		await expect(args.onSearchChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ severity: ["MAJOR"] }),
		);
	},
});

export const Loading = meta.story({
	args: { problems: { status: "loading" } },
});

/**
 * The filters changed and the list for them is on its way. The earlier rows stay, marked stale, so
 * the row that gave the command keeps the focus. The count of the new list is not known yet.
 */
export const ReadingAgain = meta.story({
	args: { problems: loadedList(reviewProblems, { isStale: true }) },
	play: async ({ canvas }) => {
		const table = canvas.getByRole("table", { name: "Problems" });
		await expect(table.closest('[aria-busy="true"]')).toHaveAttribute("data-stale", "true");
		await expect(within(table).getAllByRole("row").length).toBeGreaterThan(1);
		// The count belongs to the earlier filters, so it waits for the new list.
		await expect(canvas.queryByText(/^\d+ problems?\b/u)).toBeNull();
	},
});

/** The next page's placeholder rows continue the table in its own columns while it is busy. */
export const LoadingMore = meta.story({
	args: { problems: loadedList(reviewProblems, { hasMore: true, isLoadingMore: true }) },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, canvasElement }) => {
		await expectPlaceholderRows(canvasElement, canvas.getByRole("table", { name: "Problems" }));
	},
});

export const Empty = meta.story({
	args: { problems: loadedList([]) },
	play: async ({ canvas }) => {
		await canvas.findByText("No problems listed");
		await expect(canvas.getByText(/Personal reviews stay off this list/u)).toBeVisible();
	},
});

export const LoadFailed = meta.story({
	args: {
		problems: {
			status: "error",
			pending: false,
			error: { status: 500, detail: "The problem index is unavailable." },
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("We could not load problems")).toBeVisible();
	},
});

const retryRefresh = fn();
export const RefreshFailed = meta.story({
	args: {
		problems: loadedList(reviewProblems, {
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: retryRefresh },
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("We could not refresh problems");
		await expect(canvas.getByRole("table").querySelectorAll("tbody tr").length).toBeGreaterThan(0);
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryRefresh).toHaveBeenCalledOnce();
	},
});
