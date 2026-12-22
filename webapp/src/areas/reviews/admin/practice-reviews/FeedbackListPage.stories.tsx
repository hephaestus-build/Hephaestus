import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ReviewFeedback } from "@/api/types.gen";
import type { FacetSource } from "@/components/common/FacetMultiSelect";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";
import { withStandardPage, withWidePage } from "@/stories/decorators";
import { expectPlaceholderRows } from "@/stories/loading-more";
import { loadedList, narrowedList } from "@/stories/paged-list";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";

import { FeedbackListPage } from "./FeedbackListPage";
import {
	manyFeedback,
	practiceGroups,
	reviewFeedback,
	selects,
	workspacePractices,
} from "./fixtures";
import { practiceFacetOptions } from "./ResultFilters";
import { type FeedbackSearch, feedbackQuery, REVIEW_PAGE_SIZE } from "./review-search";
import { STORY_GROUPS } from "./story-scope-sources";

const PRACTICES: FacetSource = {
	options: practiceFacetOptions(workspacePractices, practiceGroups),
	loading: false,
	isError: false,
};

const loadMoreFeedback = fn();
const listed = (row: ReviewFeedback) => row.destination !== "CONVERSATION";
const listedFeedback = reviewFeedback.filter(listed);
const longList = manyFeedback(60).filter(listed);

/**
 * Every row a story has to choose from. It travels in the `feedback` arg because that is the prop
 * the screen reads, and {@link feedbackPage} narrows it to its first page before the screen sees it —
 * so an arg set in Controls is a pool to filter, not a page already cut.
 */
const pool = loadedList<ReviewFeedback>;

/**
 * The route fetches; this screen only draws what it is handed. To keep the facets live in a story
 * without a network, the filtering the server does is applied here — over the query object the route
 * would actually send. That is what keeps the "Why withheld" facet honest: the URL carries families
 * and `feedbackQuery` expands them to the individual reasons rows actually carry, so a story that
 * filtered on the family name would pass while the real request returned nothing.
 *
 * A row does not say which practices it belongs to, so the Practice facet narrows nothing here; that
 * it reaches the request is pinned by `-lists-route.test.tsx`.
 */
function feedbackPage(
	list: PagedListState<ReviewFeedback>,
	search: FeedbackSearch,
): PagedListState<ReviewFeedback> {
	const query = feedbackQuery(search, REVIEW_PAGE_SIZE);
	return narrowedList(
		list,
		(row) =>
			(!query.from || row.createdAt >= new Date(query.from)) &&
			(!query.to || row.createdAt < new Date(query.to)) &&
			selects(query.state, row.state) &&
			selects(query.destination, row.destination) &&
			(query.location === undefined || row.location === query.location) &&
			selects(query.stopReason, row.stopReason),
		REVIEW_PAGE_SIZE,
	);
}

const meta = preview.meta({
	component: FeedbackListPage,
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320, 768, 1440] },
	},
	decorators: [withWidePage, withStandardPage],
	tags: ["autodocs"],
	args: {
		search: {
			state: undefined,
			destination: undefined,
			withheldFamily: undefined,
			location: undefined,
		},
		onSearchChange: fn(),
		feedback: pool(listedFeedback),
		groups: STORY_GROUPS,
		practices: PRACTICES,
	},
	// The screen is controlled: with a frozen `search` prop every facet reads as dead. The rows are
	// recomputed from that search the way the route's query would be re-run.
	render: (args) => (
		<StatefulPatch initial={args.search}>
			{(search, onSearchChange) => (
				<FeedbackListPage
					{...args}
					search={search}
					onSearchChange={(patch) => {
						args.onSearchChange(patch);
						onSearchChange(patch);
					}}
					feedback={feedbackPage(args.feedback, search)}
				/>
			)}
		</StatefulPatch>
	),
});

/** The facets in a group, in order. A facet is a combobox named by its title. */
function facets(group: HTMLElement, titles: readonly string[]) {
	return within(group)
		.getAllByRole("combobox")
		.map((facet) => facet.getAttribute("aria-label") ?? "")
		.filter((name) => titles.includes(name));
}

/**
 * The withheld rows are what this set exists for: each carries its own precise sentence, and no two
 * of them say the same thing, which is what keeps the reason from reading as decoration.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await canvas.findByText("18 pieces of feedback.");
		// The same order as on every tab: the scope, which applies to every tab, with the time order
		// after its date, then this list's own facets, all in one row.
		const scope = canvas.getByRole("group", { name: "Applies to every tab" });
		await expect(facets(scope, ["Group", "Practice"])).toStrictEqual(["Group", "Practice"]);
		within(scope).getByRole("button", { name: "Composed" });
		within(scope).getByRole("combobox", { name: /Sort/u });
		const filters = canvas.getByRole("group", { name: "Filters" });
		await expect(facets(filters, ["Delivery", "Destination", "Why withheld"])).toStrictEqual([
			"Delivery",
			"Destination",
			"Why withheld",
		]);
		await expect(canvas.queryByRole("button", { name: /More filters/u })).toBeNull();
		await expect(
			canvas.getAllByTitle("Not sent. Hephaestus does not show the reason here."),
		).toHaveLength(2);
		canvas.getByTitle("Found while reviewing past work, which is measured but never sent.");
		canvas.getByTitle("The work was already merged, so a note on it would arrive too late.");
	},
});

/**
 * The endpoint sends a fixed-character cut of the stored Markdown, which on a real note ends inside
 * a fenced code block. The row previews no text at all, so none of it reaches the list: the note is
 * read on its sheet.
 */
/**
 * Feedback on a practice page names nobody to staff. Feedback on the work keeps
 * its developer: it is posted to them there, as the work names them.
 */
export const OnlyFeedbackOnTheWorkNamesItsDeveloper = meta.story({
	play: async ({ canvas }) => {
		await canvas.findByText("18 pieces of feedback.");
		await expect(canvas.queryByRole("button", { name: "Developer" })).toBeNull();
		await expect(canvas.getAllByText("Not shown").length).toBeGreaterThan(0);
	},
});

export const LongFeedbackReadsAsProse = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		await canvas.findAllByRole("link", { name: /^Open feedback /u });
		await expect(canvas.queryByText(/2 issues to tighten in this change/u)).not.toBeInTheDocument();
		await expect(canvas.queryByText(/```java/u)).not.toBeInTheDocument();
	},
});

/** Staff see feedback on the work and on practice pages. */
export const EveryRowNamesItsLocation = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		await canvas.findByText("18 pieces of feedback.");
		const table = within(canvas.getByRole("table", { name: "Feedback" }));
		await expect(table.getAllByText("On GitHub").length).toBeGreaterThan(0);
		await expect(table.getAllByText("On GitLab").length).toBeGreaterThan(0);
		await expect(table.getAllByText("On the practice page").length).toBeGreaterThan(0);
		await expect(table.queryByText("In conversation")).toBeNull();
	},
});

/** Personal feedback matches no practice, so a list narrowed to one says what stays off it. */
export const FilteredByPractice = meta.story({
	args: {
		search: {
			practiceSlug: ["thin-controllers"],
			state: undefined,
			destination: undefined,
			withheldFamily: undefined,
			location: undefined,
		},
	},
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, userEvent }) => {
		const note =
			"Feedback from personal reviews stays off this list while you filter by practice or group.";
		await expect(await canvas.findByText(note)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Clear scope" }));
		await waitFor(async () => expect(canvas.queryByText(note)).toBeNull());
	},
});

export const FilterToOneDestination = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("18 pieces of feedback.");
		const trigger = canvas.getByRole("combobox", { name: "Destination" });
		await userEvent.click(trigger);
		const listbox = await screen.findByRole("listbox", { name: "Destination options" });
		const options = within(listbox);
		await expect(options.getByRole("option", { name: /On the work/u })).toBeVisible();
		await expect(options.queryByRole("option", { name: /In conversation/u })).toBeNull();
		await userEvent.click(options.getByRole("option", { name: /On the practice page/u }));
		await userEvent.click(trigger);
		await canvas.findByText(/match(?:es)? your filters\./u);
		const table = within(canvas.getByRole("table", { name: "Feedback" }));
		await expect(table.queryByText("On GitHub")).not.toBeInTheDocument();
		await expect(table.getAllByText("On the practice page").length).toBeGreaterThan(0);
		await expect(table.queryByText("In conversation")).toBeNull();
	},
});

/**
 * The facet offers families rather than every withholding reason, which is what fits it on the
 * toolbar. A row still shows its own precise sentence; only the question is grouped.
 */
export const WhyWithheldFacetOpen = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Why withheld" }));
		const listbox = await screen.findByRole("listbox");
		await within(listbox).findByRole("option", { name: /The work moved on/u });
		within(listbox).getByRole("option", { name: /Reason not shown/u });
	},
});

/** Filtering by a family returns exactly the rows whose own sentence sits under that heading. */
export const FilterToOneWithholdingFamily = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("18 pieces of feedback.");
		const trigger = canvas.getByRole("combobox", { name: "Why withheld" });
		await userEvent.click(trigger);
		const listbox = await screen.findByRole("listbox", { name: "Why withheld options" });
		await userEvent.click(
			await within(listbox).findByRole("option", { name: /Reason not shown/u }),
		);
		// Closed again: these facets are multi-select and stay open after a choice, so the next facet
		// would otherwise put a second listbox on screen.
		await userEvent.click(trigger);
		await canvas.findByText("2 pieces of feedback match your filters.");
		await expect(
			canvas.getAllByTitle("Not sent. Hephaestus does not show the reason here."),
		).toHaveLength(2);

		await userEvent.click(canvas.getByRole("combobox", { name: "Destination" }));
		const destinations = await screen.findByRole("listbox", { name: "Destination options" });
		await userEvent.click(
			await within(destinations).findByRole("option", { name: /On the practice page/u }),
		);
		await userEvent.keyboard("{Escape}");
		await canvas.findByText("No feedback matches these filters");
		await userEvent.click(canvas.getByRole("button", { name: "Clear all filters" }));
		await canvas.findByText("18 pieces of feedback.");
	},
});

/**
 * Composed order is the server's, like every other: the control only puts the choice in the search
 * the route turns into a request, and `-lists-route.test.tsx` pins that the endpoint spells it `sort`.
 */
export const SortOldestFirst = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ args, canvas, userEvent }) => {
		await canvas.findByText("18 pieces of feedback.");
		await userEvent.click(canvas.getByRole("combobox", { name: /Sort/u }));
		await userEvent.click(await screen.findByRole("option", { name: "Oldest first" }));
		await expect(args.onSearchChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ order: "OLDEST" }),
		);
	},
});

/**
 * More feedback than the first page: the count is the server's, and the next page is asked for when
 * the end of the list scrolls into view.
 */
export const LoadsMoreAtTheEnd = meta.story({
	args: { feedback: pool(longList, { onLoadMore: loadMoreFeedback }) },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		await canvas.findByText(`${longList.length} pieces of feedback.`);
		const more = canvas.getByRole("button", { name: "Show more feedback" });
		more.scrollIntoView();
		await waitFor(async () => expect(loadMoreFeedback).toHaveBeenCalled());
	},
});

/** The next page's placeholder rows continue the table in its own columns while it is busy. */
export const LoadingMore = meta.story({
	args: { feedback: pool(listedFeedback, { hasMore: true, isLoadingMore: true }) },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, canvasElement }) => {
		await expectPlaceholderRows(canvasElement, canvas.getByRole("table", { name: "Feedback" }));
	},
});

export const Mobile = meta.story({
	parameters: {
		chromatic: { disableSnapshot: true },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await canvas.findByText("18 pieces of feedback.");
		await expectNoPageOverflow();
	},
});

/**
 * The error arrives as a prop, so nothing here depends on a request failing at the right moment. A
 * status-less error is the one that reads "check your connection" — see `QueryErrorAlert`.
 */
export const LoadFailed = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	args: { feedback: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ canvas }) => {
		await canvas.findByText("We could not load feedback");
	},
});

export const Loading = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	args: { feedback: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("table", { name: "Feedback" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
	},
});

/** The full list is empty before the reader applies a filter. */
export const NoFeedbackYet = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	args: { feedback: pool([]) },
	play: async ({ canvas }) => {
		await canvas.findByText("No feedback listed");
	},
});

const retryRefresh = fn();
export const RefreshFailed = meta.story({
	args: {
		feedback: loadedList(listedFeedback, {
			refreshFailure: { error: { status: 503 }, pending: false, onRetry: retryRefresh },
		}),
	},
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("We could not refresh feedback");
		await expect(canvas.getByRole("table").querySelectorAll("tbody tr").length).toBeGreaterThan(0);
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryRefresh).toHaveBeenCalledOnce();
	},
});
