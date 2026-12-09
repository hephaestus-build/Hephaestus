import type { ComponentProps } from "react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { buttonVariants } from "@/components/ui/button";
import {
	expectNoPageOverflow,
	expectReachableControls,
	expectReachableInlineLinks,
} from "@/stories/reflow";

import { useStoryFeedbackResponses } from "@/stories/feedback-ratings";
import { detailReviews } from "@/stories/practice-detail-story-mock-data";

import { ItemFeedbackPage } from "./ItemFeedbackPage";
import type { ReviewFeedState } from "./reviews";

function Answerable(props: ComponentProps<typeof ItemFeedbackPage>) {
	const responses = useStoryFeedbackResponses();
	return <ItemFeedbackPage {...props} responses={responses} />;
}

const readyFeed = {
	status: "ready",
	reviews: detailReviews,
	hasMore: false,
	isLoadingMore: false,
	onLoadMore: fn(),
} satisfies ReviewFeedState;

const meta = preview.meta({
	component: ItemFeedbackPage,
	tags: ["autodocs"],
	parameters: { layout: "padded" },
	args: { feed: readyFeed },
	render: (args) => <Answerable {...args} />,
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		// The reader arrives from a comment on the work, so the page names which work it is.
		await expect(
			canvas.getByRole("heading", { level: 1, name: "Your feedback on pull request #902" }),
		).toBeVisible();
		await expect(canvas.getAllByRole("link", { name: /^#902\b/u })[0]).toHaveAttribute(
			"href",
			detailReviews[0]?.review.item.url ?? "",
		);
		await expect(canvas.getByText(/Only you see your answers and notes/u)).toBeVisible();
		// An answer to private feedback holds back only private feedback, so the promise names both places.
		await expect(
			canvas.getByText(
				/later private feedback does not raise the same point again\. If you answered a comment on the work, a later comment on the work does not raise it either\./u,
			),
		).toBeVisible();
		await expect(canvas.getByRole("list", { name: "Reviews" })).toBeVisible();
		await expect(
			canvas.getAllByRole("group", { name: /^Your response to the feedback/u }),
		).toHaveLength(2);
	},
});

/** A reader who arrives from a comment on the work finds the way to all their feedback. */
export const WithProfileLink = meta.story({
	args: {
		profileLink: (
			<a href="#practice-profile" className={buttonVariants({ variant: "outline", size: "sm" })}>
				See all your feedback
			</a>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "See all your feedback" })).toBeVisible();
	},
});

export const FocusableHeading = meta.story({
	args: { headingId: "item-feedback-heading" },
	play: async ({ canvas }) => {
		const heading = canvas.getByRole("heading", { level: 1 });
		await expect(heading).toHaveAttribute("id", "item-feedback-heading");
		await expect(heading).toHaveAttribute("tabindex", "-1");
	},
});

export const NoReadableResults = meta.story({
	args: { feed: { ...readyFeed, reviews: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You have no feedback on this work")).toBeVisible();
		canvas.getByText(/only they can answer it here/u);
		canvas.getByText(/Observations can be hidden|observations can be hidden/u);
		// Nothing is here to mark or disagree with, so the page does not say how.
		await expect(canvas.queryByText(/Mark feedback addressed/u)).toBeNull();
		await expect(canvas.queryByText(/written for somebody else/u)).toBeNull();
		await expect(canvas.queryByRole("list", { name: "Reviews" })).toBeNull();
	},
});

export const Loading = meta.story({
	args: { feed: { status: "loading" } },
	play: async ({ canvas }) => {
		canvas.getByText("Loading reviews…");
		await expect(canvas.queryByRole("list", { name: "Reviews" })).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		feed: {
			status: "error",
			pending: false,
			error: { status: 500, detail: "The review history is temporarily unavailable." },
			onRetry: fn(),
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load reviews")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.feed.status !== "error") {
			throw new Error("This story is the error branch");
		}
		await expect(args.feed.onRetry).toHaveBeenCalledOnce();
	},
});

export const ReadOnly = meta.story({
	render: (args) => <ItemFeedbackPage {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Reviews" })).toBeVisible();
		await expect(canvas.queryByRole("group")).toBeNull();
		// No responses here, so the page does not tell the reader how to give one.
		await expect(canvas.queryByText(/Mark feedback addressed/u)).toBeNull();
		await expect(canvas.queryByText(/Workspace admins read your reason/u)).toBeNull();
	},
});

export const Reflow = meta.story({
	...WithProfileLink.input,
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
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
