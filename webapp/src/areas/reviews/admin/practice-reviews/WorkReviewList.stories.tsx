import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { WITHHELD_CONTENT } from "@/areas/reviews/vocabulary/review-content-state";
import { levelsOpenedBy, listOpenedBy } from "@/test/detail-stack";

import { resultCounts, reviews } from "./fixtures";
import { WorkReviewList } from "./WorkReviewList";

const [first] = reviews;
if (first === undefined) {
	throw new Error("The fixtures have no review");
}
const id = (n: number) => `00000000-0000-4000-8000-00000000000${n}`;

const newest = {
	...first,
	id: id(1),
	origin: "EVENT" as const,
	status: "COMPLETE" as const,
	contentState: "SHOWN" as const,
	progress: null,
	stopReason: null,
	results: resultCounts(["MET", "MET", "NOT_MET", "DOES_NOT_APPLY"]),
	createdAt: new Date("2026-07-28T09:42:00Z"),
};

const requested = {
	...newest,
	id: id(2),
	origin: "REQUEST" as const,
	results: resultCounts(["NOT_MET"]),
	createdAt: new Date("2026-07-27T16:05:00Z"),
};

/**
 * The reviews of one piece of work, on its sheet. Each says when it was created, its state and what
 * it observed, and opens its own sheet.
 */
const meta = preview.meta({
	component: WorkReviewList,
	parameters: { layout: "padded", chromatic: { viewports: [320, 1440] } },
	tags: ["autodocs"],
	args: {
		workspaceSlug: "demo",
		itemId: "42",
		reviews: { status: "ready", reviews: [newest, requested], total: 2 },
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		const rows = within(canvas.getByRole("list", { name: "Reviews of this work" })).getAllByRole(
			"listitem",
		);
		await expect(rows).toHaveLength(2);
		await expect(rows[0]).toHaveTextContent(/2 met · 1 not met · 1 does not apply/u);
		await expect(rows[0]).toHaveTextContent(/^Review.*Event · /u);
		await expect(rows[1]).toHaveTextContent(/^Review.*Requested · /u);
		const links = canvas.getAllByRole("link", { name: /review, /iu });
		await expect(links.map((link) => levelsOpenedBy(link))).toEqual([
			[`review:${newest.id}`],
			[`review:${requested.id}`],
		]);
	},
});

/** The states in which a review has no counts to show. Each says why, and none reads as "nothing found". */
export const WithoutCounts = meta.story({
	args: {
		reviews: {
			status: "ready",
			reviews: [
				{ ...newest, status: "RUNNING", results: resultCounts([]) },
				{
					...newest,
					id: id(3),
					status: "FAILED",
					stopReason: "TIMED_OUT",
					results: resultCounts([]),
				},
				{
					...newest,
					id: id(4),
					audience: { kind: "PERSONAL", teamProjectId: null },
					results: null,
				},
				{ ...newest, id: id(5), contentState: "HIDDEN", results: null },
				{
					...newest,
					id: id(6),
					audience: { kind: "PERSONAL", teamProjectId: null },
					status: "FAILED",
					stopReason: "TIMED_OUT",
					results: null,
				},
			],
			total: 5,
		},
	},
	play: async ({ canvas }) => {
		const rows = within(canvas.getByRole("list", { name: "Reviews of this work" })).getAllByRole(
			"listitem",
		);
		await expect(rows[0]).toHaveTextContent("No observations yet");
		await expect(rows[1]).toHaveTextContent("It ran past the time it is allowed and was stopped.");
		await expect(rows[2]).toHaveTextContent(
			/^Personal review.*Observations from personal reviews stay private\.$/u,
		);
		await expect(rows[3]).toHaveTextContent(WITHHELD_CONTENT.HIDDEN);
		await expect(rows[4]).toHaveTextContent(
			"It ran past the time it is allowed and was stopped. Observations from personal reviews stay private.",
		);
	},
});

/** The sheet lists the newest reviews; the Reviews tab has all of them. */
export const MoreThanListed = meta.story({
	args: { reviews: { status: "ready", reviews: [newest, requested], total: 31 } },
	play: async ({ canvas }) => {
		const all = canvas.getByRole("link", { name: "View all 31 reviews" });
		await expect(listOpenedBy(all)).toEqual({ list: undefined, search: { itemId: "42" } });
	},
});

export const Empty = meta.story({
	args: { reviews: { status: "ready", reviews: [], total: 0 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No reviews of this work to show.")).toBeVisible();
	},
});

/** A file that only a review of its repository includes. The list must not say that no review has it. */
export const OnlyInOtherReviews = meta.story({
	args: { reviews: { status: "ready", reviews: [], total: 0 }, inOtherReviews: true },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^A review of other work, such as its repository, also includes this work/u),
		).toBeVisible();
		await expect(canvas.queryByText("No reviews of this work to show.")).toBeNull();
	},
});

export const Loading = meta.story({ args: { reviews: { status: "loading" } } });

export const LoadFailed = meta.story({
	args: {
		reviews: { status: "error", pending: false, error: new Error("Network down"), onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load the reviews of this work")).toBeVisible();
	},
});

export const FeedbackNotWritten = meta.story({
	args: {
		reviews: {
			status: "ready",
			total: 1,
			reviews: [{ ...newest, feedbackAfterReview: { work: "NOT_WRITTEN" } }],
		},
	},
});
