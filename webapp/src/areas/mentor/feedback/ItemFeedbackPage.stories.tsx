import type { ComponentProps } from "react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { document as reviewedDocument } from "@/stories/practice-profile-story-mock-data";

import {
	expectNoPageOverflow,
	expectReachableControls,
	expectReachableInlineLinks,
} from "@/stories/reflow";

import { ItemReviewsExample } from "@/stories/feedback-rows";
import { detailReviews } from "@/stories/practice-detail-story-mock-data";

import { ItemFeedbackPage } from "./ItemFeedbackPage";

/** The reviews the route reads, which it draws into the page. */
type ReviewFeedState = ComponentProps<typeof ItemReviewsExample>["feed"];

const readyFeed = {
	status: "ready",
	reviews: detailReviews,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
} satisfies ReviewFeedState;

const failedFeed = {
	status: "error",
	pending: false,
	error: { status: 500, detail: "The review history is temporarily unavailable." },
	onRetry: fn(),
} satisfies ReviewFeedState;

/** The reviews and the work they are of, as the route reads them: the reader may answer. */
const meta = preview.meta({
	decorators: [withStandardPage],
	component: ItemFeedbackPage,
	tags: ["page"],
	parameters: { layout: "fullscreen" },
	args: {
		item: detailReviews[0]?.review.item,
		answerable: true,
		reviews: <ItemReviewsExample feed={readyFeed} answerable />,
	},
	argTypes: {
		// A drawn element, which no control can produce.
		reviews: { control: false },
	},
});

/** Read the effects of a disagreement before you decide how to respond. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		// The reader arrives from a comment on the work, so the page names which work it is.
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Your feedback on pull request #902" }),
		).toBeVisible();
		await expect(
			canvas.getAllByRole("link", {
				name: /Move the practice loader into the catalogue package.*#902/u,
			})[0],
		).toHaveAttribute("href", "https://github.com/HephaestusTest/practice-validation/pull/902");
		const help = canvas.getByRole("button", { name: "What happens if I disagree?" });
		await expect(help).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(help);
		await expect(canvas.getByText(/later reviews of this work/u)).toBeVisible();
		await expect(canvas.getByText(/unless you ask about it/u)).toBeVisible();
		await expect(canvas.getByText(/unless something else closed it/u)).toBeVisible();
		await userEvent.keyboard("{Enter}");
		await expect(help).toHaveAttribute("aria-expanded", "false");
		await expect(help).toHaveFocus();
		await expect(canvas.getByRole("list", { name: "Reviews" })).toBeVisible();
		await expect(
			canvas.getAllByRole("group", { name: /^Your response to the feedback/u }),
		).toHaveLength(2);
	},
});

/** A reader who arrives from a comment on the work finds the way to all their feedback. */
export const WithProfileLink = meta.story({
	args: {
		profileLink: <a href="#practice-profile" />,
	},
	play: async ({ canvas }) => {
		const back = canvas.getByRole("link", { name: "See all your feedback" });
		await expect(back).toHaveAttribute("href", "#practice-profile");
		await expect(back.getBoundingClientRect().bottom).toBeLessThan(
			canvas.getByRole("heading", { level: 1 }).getBoundingClientRect().top,
		);
	},
});

export const Document = meta.story({
	args: {
		item: reviewedDocument(20, "How to walk through a release"),
		reviews: <ItemReviewsExample feed={{ ...readyFeed, reviews: [] }} />,
		answerable: false,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Your feedback on this document" }),
		).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: /How to walk through a release/u }),
		).toHaveAttribute("href", "https://outline.example.com/doc/20");
	},
});

export const UnavailableWork = meta.story({
	args: {
		item: { id: "45", kind: "design.board", reference: { availability: "UNAVAILABLE" } },
		reviews: <ItemReviewsExample feed={{ ...readyFeed, reviews: [] }} />,
		answerable: false,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Your feedback on this work" }),
		).toBeVisible();
		await expect(canvas.queryByRole("link")).toBeNull();
		await expect(canvas.queryByText(/board/iu)).toBeNull();
	},
});

export const NoReadableResults = meta.story({
	args: {
		item: undefined,
		answerable: false,
		reviews: <ItemReviewsExample feed={{ ...readyFeed, reviews: [] }} answerable />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You have no feedback on this work")).toBeVisible();
		canvas.getByText(/Only the author can respond to feedback here/u);
		canvas.getByText(/hides observations when it cannot verify access/u);
		// Nothing is here to mark or disagree with, so the page does not say how.
		await expect(canvas.queryByRole("button", { name: "What happens if I disagree?" })).toBeNull();
		await expect(canvas.queryByText(/written for somebody else/u)).toBeNull();
		await expect(canvas.queryByRole("list", { name: "Reviews" })).toBeNull();
	},
});

export const Loading = meta.story({
	args: {
		item: undefined,
		answerable: false,
		reviews: <ItemReviewsExample feed={{ status: "loading" }} answerable />,
	},
	play: async ({ canvas }) => {
		await canvas.findByText("Loading reviews…");
		await expect(canvas.queryByRole("list", { name: "Reviews" })).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		item: undefined,
		answerable: false,
		reviews: <ItemReviewsExample feed={failedFeed} answerable />,
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load reviews")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(failedFeed.onRetry).toHaveBeenCalledOnce();
	},
});

export const ReadOnly = meta.story({
	args: { answerable: false, reviews: <ItemReviewsExample feed={readyFeed} /> },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Reviews" })).toBeVisible();
		await expect(canvas.queryByRole("group")).toBeNull();
		// No responses here, so the page does not tell the reader how to give one.
		await expect(canvas.queryByRole("button", { name: "What happens if I disagree?" })).toBeNull();
	},
});

export const Reflow = meta.story({
	...WithProfileLink.input,
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "What happens if I disagree?" }));
		await expectNoPageOverflow();
		for (const number of ["#898", "#884"]) {
			const identity = canvas.getByText((text) => text.endsWith(number));
			await expect(identity.scrollWidth).toBeLessThanOrEqual(identity.clientWidth);
		}
		await expectReachableControls([canvas.getByRole("link", { name: "See all your feedback" })]);
		for (const review of canvas.getAllByRole("group", {
			name: /^Your response to the feedback/u,
		})) {
			await expectReachableControls(
				within(review).getAllByRole("button", {
					name: /Addressed|Disagree|Not applicable|Clear response/u,
				}),
			);
		}
		await expectReachableInlineLinks(
			canvas.getAllByRole("link", { name: /^(?!See all your feedback$)\S/u }),
		);
	},
});
