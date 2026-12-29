import preview from "#.storybook/preview";

import { expect, fn } from "storybook/test";

import { withProvider } from "@/stories/decorators";
import {
	detailResult,
	detailReviews,
	focusedChanges,
} from "@/stories/practice-detail-story-mock-data";
import { observationDetail } from "@/stories/practice-level-parts";
import { StatefulPatch } from "@/stories/stateful";

import type { ObservationFilter } from "./observation-filter";
import { PracticeObservations } from "./PracticeObservations";

/**
 * The practice level's Observations tab, as the route draws it into the level. The level's own
 * stories show it in place, with the timeframe beside the tabs.
 */
const meta = preview.meta({
	component: PracticeObservations,
	parameters: { layout: "padded" },
	decorators: [withProvider("GITHUB")],
	args: {
		practice: focusedChanges,
		feed: {
			status: "ready",
			reviews: detailReviews,
			hasMore: false,
			isLoadingMore: false,
			onLoadMore: fn(),
		},
		filter: {},
		renderObservation: (result) =>
			result.id === detailResult.id ? observationDetail(detailResult) : undefined,
		skeletonRows: 3,
	},
	argTypes: {
		// A discriminated union renders as a free-text box, which cannot produce a valid value.
		feed: { control: false },
	},
	// The filter lives in the route's search; the story holds it in state.
	render: (args) => (
		<StatefulPatch<{ filter: ObservationFilter }> initial={{ filter: args.filter }}>
			{(state, patch) => (
				<PracticeObservations
					{...args}
					filter={state.filter}
					onFilterChange={(filter) => {
						args.onFilterChange?.(filter);
						patch({ filter });
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Reviews" })).toBeVisible();
		await expect(canvas.getByRole("searchbox", { name: "Search observations" })).toBeVisible();
		// Only this practice's observations, the newest first.
		await expect(canvas.getAllByText(detailResult.summary ?? "")).not.toHaveLength(0);
	},
});

/** The reader types: the history narrows and the filter reaches the route. Clear removes it from the filter. */
export const Search = meta.story({
	args: { onFilterChange: fn() },
	play: async ({ args, canvas, userEvent }) => {
		const search = canvas.getByRole("searchbox", { name: "Search observations" });
		await userEvent.type(search, "x");
		await expect(args.onFilterChange).toHaveBeenLastCalledWith({
			query: "x",
			observationId: undefined,
			workId: undefined,
		});
		await userEvent.click(canvas.getByRole("button", { name: "Clear search" }));
		await expect(args.onFilterChange).toHaveBeenLastCalledWith({
			query: undefined,
			observationId: undefined,
			workId: undefined,
		});
		await expect(search).toHaveFocus();
	},
});

export const Empty = meta.story({
	args: {
		feed: { status: "ready", reviews: [], hasMore: false, isLoadingMore: false, onLoadMore: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No observations yet")).toBeVisible();
		await expect(canvas.getByText("They appear after Hephaestus reviews your work.")).toBeVisible();
		// Nothing to narrow, so no filter bar.
		await expect(canvas.queryByRole("searchbox")).toBeNull();
	},
});

export const NothingMatches = meta.story({
	args: { filter: { query: "no such work" } },
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("No observations match your filters")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Clear filters" }));
		await expect(canvas.getByRole("list", { name: "Reviews" })).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { feed: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading reviews…");
		await expect(canvas.queryByRole("list", { name: "Reviews" })).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		feed: { status: "error", pending: false, error: { status: 503 }, onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load reviews")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.feed.status !== "error") {
			throw new Error("This story renders the error state.");
		}
		await expect(args.feed.onRetry).toHaveBeenCalledOnce();
	},
});
