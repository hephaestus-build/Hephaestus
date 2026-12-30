import { expect, fn, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import type { ItemEvent, ReviewRef } from "@/api/types.gen";

import { eventLabel, reviewItem, trackerIssue } from "@/areas/reviews/practice-trace/fixtures";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import {
	expectSectionHeadings,
	expectSectionLines,
	expectSectionsFold,
} from "@/stories/section-lines";

import { levelsOpenedBy } from "@/test/detail-stack";
import {
	itemEventsOf,
	mergedPullRequestFacts,
	openIssueFacts,
	pullRequestReviewItem,
	resultCounts,
	reviewDetailCompleted,
	reviews,
} from "./fixtures";
import { forgetLevelFolds } from "./level-folds";
import { SHEET_SECTIONS } from "./RecordSheet";
import { itemLevel, reviewLevel } from "./review-levels";

import { WorkLevel } from "./WorkLevel";

const retryItem = fn();
const REQUESTED_REVIEW_ID = "0f2b7c1e-9a3d-4c5b-8e1f-2d6a7b8c9d01";
const reviewItemEvents = itemEventsOf(reviewDetailCompleted);
const sourceRetry = new Date(reviewDetailCompleted.createdAt.getTime() + 31 * 60_000);

/** The reviews of the work, as the Reviews tab lists them. */
const itemReviews = reviews.filter((review) => review.item.id === reviewItem.id);
const noReviews = { status: "ready" as const, reviews: [], total: 0 };

const requestedReview: ReviewRef = {
	id: reviewDetailCompleted.id,
	item: reviewItem,
	itemVersion: reviewDetailCompleted.itemVersion ?? undefined,
	kind: "ITEM",
	origin: "REQUEST",
	status: "RUNNING",
	createdAt: reviewDetailCompleted.createdAt,
};

/** The same reviews once someone asked for the newest one, so the header and the list agree. */
const withRequested = itemReviews.map((review) =>
	review.id === requestedReview.id ? { ...review, origin: requestedReview.origin } : review,
);

const withheldEvents = reviewItemEvents.slice(0, 1).map((event) => ({
	...event,
	state: "WITHHELD" as const,
	reason: "GATE_WITHHELD" as const,
	reviewId: null,
}));

const path = { behind: [{ label: "Practice reviews", depth: 0 }], onClose: fn() };
const meta = preview.meta({
	component: WorkLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	tags: ["drawer-level"],
	args: {
		workspaceSlug: "demo",
		path,
		item: { status: "ready", item: reviewItem },
		events: { status: "ready", events: reviewItemEvents },
		facts: { status: "ready", facts: mergedPullRequestFacts.facts },
		eventLabel,
		reviewList: { status: "ready", reviews: itemReviews, total: itemReviews.length },
		onRequestReview: fn(),
	},
	argTypes: { path: { control: false }, eventLabel: { control: false } },
	render: (args) => (
		<InLevelStack entry={itemLevel(reviewItem.id)} path={path}>
			{(level) => <WorkLevel {...args} {...level} />}
		</InLevelStack>
	),
	// A fold is kept in this browser, so every story starts with all sections open.
	beforeEach: () => {
		forgetLevelFolds("work");
		return () => forgetLevelFolds("work");
	},
});

export const WaitingForChanges = meta.story({
	args: {
		events: {
			status: "ready",
			events: reviewItemEvents.slice(-1).map<ItemEvent>((event) => ({
				...event,
				state: "WAITING",
				reason: "QUIET_WINDOW",
				retryAt: new Date(event.occurredAt.getTime() + 30 * 60_000),
			})),
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const due = panel.getByText(/Next check due/u);
		await expect(due.querySelector("time")).toHaveAttribute("datetime");
	},
});

export const SourceUnavailable = meta.story({
	args: {
		events: {
			status: "ready",
			events: reviewItemEvents.map<ItemEvent>((event, index) => {
				const fact = { ...event, reviewId: null, retryAt: null };
				if (index === 0) {
					return { ...fact, state: "EXPIRED", reason: "PENDING_DEADLINE_EXCEEDED" };
				}
				if (index === 1) {
					return { ...fact, state: "RECORDED", reason: null, decidedAt: null };
				}
				return { ...fact, state: "WAITING", reason: "SOURCE_UNAVAILABLE", retryAt: sourceRetry };
			}),
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const history = within(panel.getByRole("list", { name: "History" }));
		history.getByText(/Expired/u);
		history.getByText(/Recorded/u);
		history.getByText(/Hephaestus could not read the work/u);
		await expect(history.getByText(/Next check due/u).querySelector("time")).toHaveAttribute(
			"datetime",
			sourceRetry.toISOString(),
		);
	},
});

export const WithEvents = meta.story({
	play: async ({ args, userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expect(
			panel.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent),
		).toStrictEqual([
			SHEET_SECTIONS.what,
			"Reviews",
			SHEET_SECTIONS.state,
			SHEET_SECTIONS.technical,
		]);
		// One line between each two sections, one section size, and every section folds.
		await expectSectionLines(panelElement, 3);
		await expectSectionHeadings(panelElement);
		await expectSectionsFold(panelElement, userEvent);
		const history = within(panel.getByRole("list", { name: "History" }));
		await expect(history.getAllByRole("listitem")).toHaveLength(reviewItemEvents.length);
		await expect(panelElement.querySelector("[data-sheet-status]")).toHaveTextContent(
			`${reviewItemEvents.length} events, 1 started a review`,
		);
		history.getByText(/The assigned AI model was unavailable\./u);
		await expect(history.getByRole("link", { name: "Open AI models" })).toHaveAttribute(
			"href",
			expect.stringContaining("/admin/models"),
		);
		panel.getByText("feature/retry-service → main");
		await expect(panel.getByRole("link", { name: /^Failing\b/u })).toHaveAttribute(
			"href",
			expect.stringContaining("/checks"),
		);
		await userEvent.click(panel.getByRole("button", { name: "Request review" }));
		await expect(args.onRequestReview).toHaveBeenCalledOnce();
	},
});

/** One section folds by its heading button and opens again; header and title stay. */
export const FoldsASection = meta.story({
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		const button = panel.getByRole("button", { name: SHEET_SECTIONS.what });
		const content = document.getElementById(String(button.getAttribute("aria-controls")));
		await expect(button).toHaveAttribute("aria-expanded", "true");
		await expect(content).not.toHaveAttribute("hidden");
		await userEvent.click(button);
		await expect(button).toHaveAttribute("aria-expanded", "false");
		await expect(content).toHaveAttribute("hidden");
		await userEvent.click(button);
		await expect(button).toHaveAttribute("aria-expanded", "true");
		await expect(content).not.toHaveAttribute("hidden");
	},
});

/** A saved fold leaves a failed facts read and Retry visible. */
export const FoldedFactsFail = meta.story({
	play: async ({ args, mount, userEvent }) => {
		await mount();
		let panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: SHEET_SECTIONS.what }));
		await expect(panel.getByRole("button", { name: SHEET_SECTIONS.what })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
		const retry = fn();
		await mount(
			<InLevelStack entry={itemLevel(reviewItem.id)} path={path}>
				{(level) => (
					<WorkLevel
						{...args}
						{...level}
						facts={{
							status: "error",
							pending: false,
							error: new Error("Network down"),
							onRetry: retry,
						}}
					/>
				)}
			</InLevelStack>,
		);
		panel = within(await settledDrawerPanel());
		await expect(
			panel.getByText("We could not load what the provider reports about this work"),
		).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeEnabled();
		await mount(
			<InLevelStack entry={itemLevel(reviewItem.id)} path={path}>
				{(level) => <WorkLevel {...args} {...level} />}
			</InLevelStack>,
		);
		panel = within(await settledDrawerPanel());
		const restored = panel.getByRole("button", { name: SHEET_SECTIONS.what });
		await expect(restored).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(restored);
		await expect(restored).toHaveAttribute("aria-expanded", "true");
	},
});

/** A saved fold leaves a failed events read and Retry visible. */
export const FoldedEventsFail = meta.story({
	play: async ({ args, mount, userEvent }) => {
		await mount();
		let panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: SHEET_SECTIONS.state }));
		await expect(panel.getByRole("button", { name: SHEET_SECTIONS.state })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
		const retry = fn();
		await mount(
			<InLevelStack entry={itemLevel(reviewItem.id)} path={path}>
				{(level) => (
					<WorkLevel
						{...args}
						{...level}
						events={{
							status: "error",
							pending: false,
							error: new Error("Network down"),
							onRetry: retry,
						}}
					/>
				)}
			</InLevelStack>,
		);
		panel = within(await settledDrawerPanel());
		await expect(panel.getByText("We could not load the events on this work")).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeEnabled();
		await mount(
			<InLevelStack entry={itemLevel(reviewItem.id)} path={path}>
				{(level) => <WorkLevel {...args} {...level} />}
			</InLevelStack>,
		);
		panel = within(await settledDrawerPanel());
		const restored = panel.getByRole("button", { name: SHEET_SECTIONS.state });
		await expect(restored).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(restored);
		await expect(restored).toHaveAttribute("aria-expanded", "true");
	},
});

/** Upgraded history: each event started a review it no longer links to. The header counts what the badges say. */
export const StartedEventsWithoutReviewLink = meta.story({
	args: {
		events: {
			status: "ready",
			events: reviewItemEvents
				.slice(0, 2)
				.map((event) => ({ ...event, state: "STARTED" as const, reviewId: null })),
		},
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		await expect(panelElement.querySelector("[data-sheet-status]")).toHaveTextContent(
			"2 events, 2 started a review",
		);
	},
});

export const RequestBlockedWhileRunning = meta.story({
	args: { requestBlocked: "A review of this work is already queued or running." },
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		const button = panel.getByRole("button", { name: "Request review" });
		await expect(button).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(button);
		await expect(args.onRequestReview).not.toHaveBeenCalled();
	},
});

export const IssueFacts = meta.story({
	args: {
		item: { status: "ready", item: trackerIssue },
		events: { status: "ready", events: [] },
		reviewList: noReviews,
		facts: { status: "ready", facts: openIssueFacts.facts },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText("grace");
		await expect(panel.queryByText("Branch")).toBeNull();
		await expect(panel.queryByText("Checks")).toBeNull();
	},
});

export const PartOfAPullRequest = meta.story({
	args: {
		item: { status: "ready", item: pullRequestReviewItem },
		events: { status: "ready", events: [] },
		reviewList: noReviews,
		facts: { status: "ready", facts: [] },
		onRequestReview: undefined,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			levelsOpenedBy(panel.getByRole("link", { name: "Open the work it belongs to" })),
		).toEqual(["item:42"]);
		await expect(panel.queryByRole("button", { name: "Request review" })).toBeNull();
	},
});

export const NoEvents = meta.story({
	args: { events: { status: "ready", events: [] }, reviewList: noReviews },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		panel.getByText("No event was recorded on this work.");
		await expect(panelElement.querySelector("[data-sheet-status]")).toBeNull();
	},
});

/** A board: the sheet has the reviews, and claims nothing about events. */
export const OnlyReviews = meta.story({
	args: { events: undefined, facts: undefined, onRequestReview: undefined },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("list", { name: "Reviews of this work" })).toBeVisible();
		await expect(panel.queryByRole("heading", { name: SHEET_SECTIONS.state })).toBeNull();
		await expect(panel.queryByText("No event was recorded on this work.")).toBeNull();
	},
});

export const ProviderFactsFailed = meta.story({
	args: {
		facts: { status: "error", pending: false, error: new Error("Network down"), onRetry: fn() },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText(/what the provider reports about this work/u);
		panel.getByRole("list", { name: "History" });
	},
});

export const Loading = meta.story({
	args: {
		item: { status: "loading" },
		reviews: [requestedReview],
		events: { status: "loading" },
		facts: { status: "loading" },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("heading", { name: SHEET_SECTIONS.what })).toBeNull();
		await expect(panel.queryByRole("link", { name: "Open review" })).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		item: { status: "error", pending: false, error: new Error("Network down"), onRetry: retryItem },
		reviews: [requestedReview],
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("link", { name: "Open review" })).toBeNull();
		await userEvent.click(panel.getByRole("button", { name: "Retry" }));
		await expect(retryItem).toHaveBeenCalled();
	},
});

export const RequestedReviewRunning = meta.story({
	args: {
		events: { status: "ready", events: withheldEvents },
		reviews: [requestedReview],
		reviewList: {
			status: "ready",
			reviews: withRequested.map((review) =>
				review.id === requestedReview.id
					? {
							...review,
							status: "RUNNING",
							completedAt: null,
							sealedAt: null,
							results: resultCounts([]),
						}
					: review,
			),
			total: withRequested.length,
		},
		requestBlocked: "A review of this work is already queued or running.",
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expect(panelElement.querySelector("[data-sheet-status]")).toHaveTextContent("Running");
		await expect(panel.getByRole("list", { name: "Reviews of this work" })).toHaveTextContent(
			/Running.*Requested · .*No observations yet/u,
		);
		const history = within(panel.getByRole("list", { name: "History" }));
		history.getByText("Running");
		history.getByText(/Withheld/u);
		await expect(history.getByRole("link", { name: "Requested review" })).toHaveAttribute(
			"href",
			`/w/demo/reviews/${requestedReview.id}?view=workspace`,
		);
		await expect(panel.getByRole("link", { name: "Open review" })).toHaveAttribute(
			"href",
			`/w/demo/reviews/${requestedReview.id}?view=workspace`,
		);
		await expect(panel.getByRole("button", { name: "Request review" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/**
 * The ask was accepted before any read of the work lists the new review: the sheet still shows the
 * reviews it read, and the way to the new one stands above them.
 */
export const WithRequestedReview = meta.story({
	args: {
		reviews: [
			{
				...requestedReview,
				status: "COMPLETE",
				completedAt: reviewDetailCompleted.completedAt ?? undefined,
			},
		],
		reviewList: { status: "ready", reviews: withRequested, total: withRequested.length },
		requestOutcome: (
			<ReviewRequestedNotice
				review={<DetailStackLink entry={reviewLevel(REQUESTED_REVIEW_ID)} single />}
			/>
		),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		const note = within(panel.getByRole("note"));
		// In this sheet's place, so Back returns to the work.
		await expect(
			levelsOpenedBy(note.getByRole("link", { name: "View requested review" })),
		).toStrictEqual([`review:${REQUESTED_REVIEW_ID}`]);
		await expect(panelElement.querySelector("[data-sheet-status]")).toHaveTextContent("Complete");
	},
});

export const RequestedReviewComplete = meta.story({
	args: {
		events: { status: "ready", events: withheldEvents },
		reviewList: { status: "ready", reviews: withRequested, total: withRequested.length },
		reviews: [
			{
				...requestedReview,
				status: "COMPLETE",
				completedAt: reviewDetailCompleted.completedAt ?? undefined,
			},
		],
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expect(panelElement.querySelector("[data-sheet-status]")).toHaveTextContent("Complete");
		const history = within(panel.getByRole("list", { name: "History" }));
		history.getByText("Complete");
		history.getByText(/Withheld/u);
		await expect(history.getByRole("link", { name: "Requested review" })).toHaveAttribute(
			"href",
			`/w/demo/reviews/${requestedReview.id}?view=workspace`,
		);
		await expect(panel.getByRole("button", { name: "Request review" })).not.toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const FeedbackNotWritten = meta.story({
	args: {
		reviewList: {
			status: "ready",
			total: 1,
			reviews: [{ ...reviewDetailCompleted, feedbackAfterReview: { work: "NOT_WRITTEN" } }],
		},
	},
});

export const OnWorkPage = meta.story({
	render: (args) => (
		<div className="mx-auto max-w-xl p-4">
			<h2>Review history and requests</h2>
			<WorkLevel {...args} path={undefined} />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Reviews of this work" })).toBeVisible();
		await expect(canvas.queryByRole("dialog")).toBeNull();
	},
});
