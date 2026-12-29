import { useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { ReviewRepositoryDialog } from "./ReviewRepositoryDialog";
import { ReviewWorkDialog } from "./ReviewWorkDialog";

import type { ReviewSummary } from "@/api/types.gen";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { InlineLink } from "@/components/ui/inline-link";
import { formatWeekdayDay } from "@/lib/dates";
import type { PagedListState } from "@/runtime/tanstack-query/infinite-list";
import { withStandardPage } from "@/stories/decorators";
import { expectPlaceholderRows } from "@/stories/loading-more";
import { settledPopup } from "@/stories/overlay";
import { loadedList, narrowedList } from "@/stories/paged-list";
import { expectNoPageOverflow } from "@/stories/reflow";
import { StatefulPatch } from "@/stories/stateful";
import { STORY_NOW } from "@/stories/story-clock";
import { PracticeReviewsLayout } from "./PracticeReviewsLayout";

import { reviews } from "./fixtures";
import { REVIEWABLE_ON_DEMAND } from "./job-utils";

import { REVIEW_PAGE_SIZE, type ReviewsSearch, allReviewsQuery } from "./review-search";
import { type ReviewRequestActions, ReviewsPage } from "./ReviewsPage";
import { StartReviewMenu } from "./StartReviewMenu";
import { STORY_GROUPS, STORY_PRACTICES } from "./story-scope-sources";

const onRequest = fn();
const onScan = fn();
const pullRequests = reviews
	.map(({ item }) => item)
	.filter((item) => item.kind === "scm.pull_request" && item.provider === "GITHUB");
const documents = [
	{
		id: "42",
		kind: "docs.document",
		provider: "OUTLINE",
		label: "Operations",
		title: "Retry policy",
	},
];

function StartReviewExample() {
	const [dialog, open] = useState<"scan" | "work">();
	const [kind, choose] = useState("scm.pull_request");
	const close = () => open(undefined);
	return (
		<>
			<StartReviewMenu
				onWork={() => open("work")}
				onScan={() => open("scan")}
				pastWork={<a href="/w/orbit/reviews/settings?section=past-work" />}
			/>
			{dialog === "work" && (
				<ReviewWorkDialog
					kinds={[
						{ value: "scm.pull_request", label: "GitHub · pull requests" },
						{ value: "docs.document", label: "Outline · documents" },
					]}
					kind={kind}
					page={0}
					state={{
						status: "ready",
						items: kind === "docs.document" ? documents : pullRequests,
						pages: 1,
					}}
					onChange={choose}
					onRequest={(id) => {
						onRequest(id);
						close();
					}}
					onClose={close}
				/>
			)}
			{dialog === "scan" && (
				<ReviewRepositoryDialog
					workspaceSlug="orbit"
					open
					repositories={{
						status: "ready",
						options: [{ itemId: "300", name: "ls1intum/Hephaestus" }],
					}}
					pending={false}
					onSubmit={(input) => {
						onScan(input);
						close();
					}}
					onClose={close}
				/>
			)}
		</>
	);
}
const loadMoreReviews = fn();
const retryReviews = fn();
const REQUESTED_REVIEW_ID = "0f2b7c1e-9a3d-4c5b-8e1f-2d6a7b8c9d01";

function storyRequestActions(): ReviewRequestActions {
	return {
		canRequest: (item) => REVIEWABLE_ON_DEMAND.has(item.kind),
		onRequest: fn(),
		isRequesting: () => false,
	};
}

const LIST = { name: "Practice reviews, newest first" } as const;

const dayOf = (review: ReviewSummary) => formatWeekdayDay(review.createdAt, new Date(STORY_NOW));

function reviewsFor(
	list: PagedListState<ReviewSummary>,
	search: ReviewsSearch,
): PagedListState<ReviewSummary> {
	const query = allReviewsQuery(search, REVIEW_PAGE_SIZE);
	return narrowedList(
		list,
		(review) =>
			(query.status === undefined || query.status.includes(review.status)) &&
			(query.origin === undefined || query.origin === review.origin) &&
			(query.reviewId === undefined || query.reviewId === review.id) &&
			(!query.from || review.createdAt >= query.from) &&
			(!query.to || review.createdAt < query.to),
		REVIEW_PAGE_SIZE,
	);
}

const meta = preview.meta({
	component: ReviewsPage,
	parameters: {
		layout: "fullscreen",
		chromatic: { viewports: [320, 768, 1440] },
	},
	decorators: [
		(Story) => (
			<PracticeReviewsLayout workspaceSlug="orbit">
				<Story />
			</PracticeReviewsLayout>
		),
		withStandardPage,
	],
	tags: ["page"],
	args: {
		search: { status: undefined },
		onSearchChange: fn(),
		reviews: loadedList(reviews),
		groups: STORY_GROUPS,
		practices: STORY_PRACTICES,
		workspaceSlug: "orbit",
		requestReview: storyRequestActions(),
		feedbackLink: (
			<InlineLink href="/w/orbit/admin/practices/reviews/feedback">
				Feedback from these reviews
			</InlineLink>
		),
		startReview: <StartReviewExample />,
	},
	render: (args) => (
		<StatefulPatch initial={args.search}>
			{(search, patch) => (
				<ReviewsPage
					{...args}
					search={search}
					onSearchChange={(next) => {
						patch(next);
						args.onSearchChange(next);
					}}
					reviews={reviewsFor(args.reviews, search)}
				/>
			)}
		</StatefulPatch>
	),
});

export const Default = meta.story({
	globals: { viewport: { value: "desktop" } },
	play: async ({ canvas }) => {
		const table = await canvas.findByRole("table", LIST);
		const days = [...new Set(reviews.map(dayOf))];
		await expect(days.length).toBeGreaterThan(1);
		for (const day of days) {
			within(table).getByText(day);
		}
		await expect(within(table).getAllByText("Complete").length).toBeGreaterThan(0);
		await expect(within(table).queryByRole("button", { name: "Complete" })).not.toBeInTheDocument();
		await expect(
			within(table).queryByRole("link", { name: /opens in a new tab/u }),
		).not.toBeInTheDocument();
		await expect(
			within(table).getByRole("link", { name: /^Cache the workspace member lookup.*#1423,/u }),
		).toHaveAttribute("href", "/w/orbit/reviews/11111111-1111-1111-1111-111111111111");
		await expect(
			within(table).getByRole("link", { name: /^Trace review of #1423,/u }),
		).toHaveAttribute("href", "/w/orbit/reviews/11111111-1111-1111-1111-111111111111?view=trace");
	},
});

export const ReviewARepository = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Start a review" }));
		await userEvent.click(await screen.findByRole("menuitem", { name: /^Scan a repository/u }));
		await expect(await screen.findByRole("dialog", { name: "Scan a repository" })).toBeVisible();
	},
});

export const ReviewOneItem = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Start a review" }));
		await userEvent.click(await screen.findByRole("menuitem", { name: /^Choose a work item/u }));
		const dialog = within(await screen.findByRole("dialog", { name: "Choose a work item" }));
		await userEvent.click(
			dialog.getByRole("radio", { name: /Cache the workspace member lookup/u }),
		);
		await userEvent.click(dialog.getByRole("button", { name: "Request review" }));
		await expect(onRequest).toHaveBeenCalledWith(
			pullRequests.find((item) => item.label === "#1423")?.id,
		);
	},
});

export const StatusFilter = meta.story({
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Status" }));
		await settledPopup();
		const listbox = screen.getByRole("listbox", { name: "Status options" });
		await userEvent.click(within(listbox).getByRole("option", { name: /Failed/u }));
		await userEvent.keyboard("{Escape}");
		await waitFor(() => {
			void expect(screen.queryByRole("listbox", { name: "Status options" })).toBeNull();
		});
		await expect(args.onSearchChange).toHaveBeenLastCalledWith({ status: ["FAILED"] });
		const table = await canvas.findByRole("table", LIST);
		await expect(within(table).queryByText("Complete")).not.toBeInTheDocument();
	},
});

export const RequestReviewFromARow = meta.story({
	args: { requestReview: storyRequestActions() },
	play: async ({ args, canvas, userEvent }) => {
		const table = within(await canvas.findByRole("table", LIST));
		await expect(table.getByRole("button", { name: /^Track review of #1423,/u })).toBeVisible();
		await expect(table.getByRole("link", { name: /^Trace review of #1423,/u })).toBeVisible();
		await userEvent.click(
			table.getByRole("button", { name: "Request review of pull request #1423" }),
		);
		await expect(args.requestReview.onRequest).toHaveBeenCalledOnce();
	},
});

/**
 * A row's ask was accepted before the list reads the new review, or while a filter keeps it out:
 * the way to it stands above the table all the same.
 */
export const WithRequestedReview = meta.story({
	args: {
		requestReview: storyRequestActions(),
		requestOutcome: (
			<ReviewRequestedNotice review={<a href={`/w/orbit/reviews/${REQUESTED_REVIEW_ID}`} />} />
		),
	},
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		const table = await canvas.findByRole("table", LIST);
		const note = within(canvas.getByRole("note"));
		const href = `/w/orbit/reviews/${REQUESTED_REVIEW_ID}`;
		await expect(note.getByRole("link", { name: "View requested review" })).toHaveAttribute(
			"href",
			href,
		);
		await expect(
			within(table)
				.queryAllByRole("link")
				.map((link) => link.getAttribute("href")),
		).not.toContain(href);
	},
});

export const Mobile = meta.story({
	parameters: {
		chromatic: { disableSnapshot: true },
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await canvas.findByRole("table", LIST);
		await expectNoPageOverflow();
	},
});

export const Loading = meta.story({
	args: { reviews: { status: "loading" } },
	parameters: { chromatic: { viewports: [1440] } },
	render: (args) => <ReviewsPage {...args} />,
	play: async ({ canvas }) => {
		const table = await canvas.findByRole("table", LIST);
		await expect(table).toHaveAttribute("aria-busy", "true");
		await expect(within(table).queryByRole("link")).not.toBeInTheDocument();
	},
});

export const NoReviewsYet = meta.story({
	args: { reviews: loadedList([]) },
	parameters: { chromatic: { viewports: [1440] } },
	render: (args) => <ReviewsPage {...args} />,
	play: async ({ canvas }) => {
		await canvas.findByText("No reviews yet");
		canvas.getByText("Project events, scheduled checks and review requests can start reviews.");
		await expect(canvas.queryByRole("button", { name: "Clear filters" })).not.toBeInTheDocument();
	},
});

export const NoReviewsMatch = meta.story({
	args: { reviews: loadedList([]), search: { status: ["CANCELLED"] } },
	parameters: { chromatic: { viewports: [1440] } },
	render: (args) => <ReviewsPage {...args} />,
	play: async ({ canvas }) => {
		await canvas.findByText("No reviews match these filters");
		await expect(
			canvas.queryByText("Project events, scheduled checks and review requests can start reviews."),
		).toBeNull();
		canvas.getByRole("button", { name: "Clear filters" });
	},
});

export const LoadFailed = meta.story({
	args: {
		reviews: {
			status: "error",
			pending: false,
			error: { status: 500, detail: "The review index is unavailable." },
			onRetry: retryReviews,
		},
	},
	parameters: { chromatic: { viewports: [1440] } },
	render: (args) => <ReviewsPage {...args} />,
	play: async ({ canvas, userEvent }) => {
		await canvas.findByText("Couldn’t load reviews");
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryReviews).toHaveBeenCalled();
	},
});

export const LoadsMoreAtTheEnd = meta.story({
	args: { reviews: loadedList(reviews, { hasMore: true, onLoadMore: loadMoreReviews }) },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas }) => {
		const more = await canvas.findByRole("button", { name: "Show more reviews" });
		more.scrollIntoView();
		await waitFor(async () => expect(loadMoreReviews).toHaveBeenCalled());
	},
});

/** The next page's placeholder rows continue the table in its own columns while it is busy. */
export const LoadingMore = meta.story({
	args: { reviews: loadedList(reviews, { hasMore: true, isLoadingMore: true }) },
	parameters: { chromatic: { viewports: [1440] } },
	play: async ({ canvas, canvasElement }) => {
		await expectPlaceholderRows(canvasElement, canvas.getByRole("table", LIST));
	},
});
