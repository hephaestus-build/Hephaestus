import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";
import { sourceTool } from "@/domain/items/item-kinds";
import { STORY_PRACTICES } from "@/modules/reviews/history/lists/story-scope-fixtures";

import type { ReviewFeedback } from "@/api/types.gen";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";
import { withStandardPage, withWidePage } from "@/stories/decorators";
import { loadedList, narrowedList } from "@/stories/paged-list";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";

import { reviewFeedback } from "@/mocks/fixtures/review-records";
import { FEEDBACK_PAGE_SIZE } from "@/modules/mentoring/conversations/feedback/delivery/feedback-filter";
import { type FeedbackSearch, feedbackQuery } from "./feedback-search";
import { FeedbackListPage } from "./FeedbackListPage";

const [firstFeedback] = reviewFeedback;
if (!firstFeedback) {
	throw new Error("The review fixtures must contain delivered feedback");
}

/**
 * Every row a story has to choose from. It travels in the `feedback` arg because that is the prop
 * the screen reads, and {@link feedbackPage} narrows it to its first page before the screen sees it —
 * so an arg set in Controls is a pool to filter, not a page already cut.
 */
const pool = loadedList<ReviewFeedback>;

/**
 * The route fetches; this screen only draws what it is handed. To keep the facets live in a story
 * without a network, the filtering the server does is applied here — over the query object the route
 * would actually send.
 *
 * A row does not say which practices it belongs to, so the Practice facet narrows nothing here; that
 * it reaches the request is pinned by `-lists-route.test.tsx`.
 */
function feedbackPage(
	list: PagedListState<ReviewFeedback>,
	search: FeedbackSearch,
): PagedListState<ReviewFeedback> {
	const query = feedbackQuery(search, FEEDBACK_PAGE_SIZE);
	return narrowedList(
		list,
		(row) =>
			(!query.from || row.deliveredAt >= new Date(query.from)) &&
			(!query.to || row.deliveredAt < new Date(query.to)) &&
			(query.tool === undefined ||
				(row.item !== null && sourceTool(row.item.kind) === query.tool)) &&
			(query.withdrawn === undefined || row.withdrawn === query.withdrawn),
		FEEDBACK_PAGE_SIZE,
	);
}

const meta = preview.meta({
	component: FeedbackListPage,
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320, 768, 1440] },
	},
	decorators: [withWidePage, withStandardPage],
	tags: ["page"],
	args: {
		search: {},
		onSearchChange: fn(),
		feedback: pool(reviewFeedback),
		practices: STORY_PRACTICES,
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

export const Default = meta.story({
	play: async ({ canvas }) => {
		await canvas.findByText("5 pieces of feedback.");
		// The scope applies to every tab, with the time order after its date.
		const scope = within(canvas.getByRole("group", { name: "Scope" }));
		scope.getByRole("combobox", { name: "Practice" });
		scope.getByRole("button", { name: "Delivered" });
		scope.getByRole("combobox", { name: /Sort/u });
		await expect(canvas.getAllByRole("link", { name: /^Open feedback /u })).toHaveLength(5);
		// A row previews no text.
		await expect(canvas.queryByText(/2 issues to tighten in this change/u)).not.toBeInTheDocument();
	},
});

/** The overview opens the list of one tool. Its pill clears, and every row comes back. */
export const OneTool = meta.story({
	args: { search: { tool: "GITLAB" } },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ args, canvas, userEvent }) => {
		await canvas.findByText("1 piece of feedback matches your filters.");
		await userEvent.click(canvas.getByLabelText("Clear tool filter (GitLab)"));
		await canvas.findByText("5 pieces of feedback.");
		await userEvent.click(canvas.getByRole("combobox", { name: /Sort/u }));
		await userEvent.click(await screen.findByRole("option", { name: "Oldest first" }));
		await expect(args.onSearchChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ order: "OLDEST" }),
		);
	},
});

export const Mobile = meta.story({
	parameters: {
		chromatic: { disableSnapshot: true },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await canvas.findByText("5 pieces of feedback.");
		await expectNoPageOverflow();
	},
});

/** The count belongs to the earlier filters, so it waits for the new list. */
export const ReadingAgain = meta.story({
	args: { feedback: pool(reviewFeedback, { isStale: true }) },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Feedback" })).toBeVisible();
		await expect(canvas.queryByText(/^\d+ pieces? of feedback\b/u)).toBeNull();
	},
});

/** Track in the menu of a row narrows every list to that feedback. The address holds it. */
export const Tracked = meta.story({
	args: {
		search: {
			feedbackId: firstFeedback.id,
			reviewId: firstFeedback.reviewId,
			selected: true,
		},
	},
	parameters: {
		chromatic: { viewports: [1440] },
		router: {
			initialUrl: `/?feedbackId=${firstFeedback.id}&reviewId=${firstFeedback.reviewId}&selected=true`,
		},
	},
	play: async ({ canvas, userEvent }) => {
		const tracked = canvas
			.getAllByRole("row")
			.filter((row) => row.dataset.variant === "highlighted");
		await expect(tracked).toHaveLength(1);
		for (const row of tracked) {
			await userEvent.click(within(row).getByRole("button", { name: /^Actions for feedback /u }));
		}
		await expect(
			within(await screen.findByRole("menu")).getByRole("menuitem", { name: /^Stop tracking/u }),
		).toBeVisible();
	},
});
