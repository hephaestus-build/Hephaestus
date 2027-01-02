import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";
import type { OwnItemFeedback } from "@/api/types.gen";
import { useStoryFeedbackResponses } from "@/app/feedback-ratings-example";
import { withStandardPage } from "@/stories/decorators";
import { detailFeedback, ownFeedback } from "@/stories/own-feedback-examples";
import {
	expectNoPageOverflow,
	expectReachableControls,
	expectReachableInlineLinks,
} from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";

import { ItemFeedback, type ItemFeedbackProps } from "./ItemFeedback";

const feedback: OwnItemFeedback[] = [
	{ reviewId: "00000000-0000-4000-8000-000000000101", feedback: detailFeedback },
	{
		reviewId: "00000000-0000-4000-8000-000000000111",
		feedback: ownFeedback("00000000-0000-4000-8000-000000000113", {
			deliveredAt: daysBefore(4),
			response: {
				resolution: "ADDRESSED",
				usefulness: "HELPFUL",
				comment: "Moved the bump to its own pull request.",
				createdAt: daysBefore(3),
			},
		}),
	},
];

const onRetry = fn();

function AnswerableItemFeedback(props: ItemFeedbackProps) {
	return <ItemFeedback {...props} responses={useStoryFeedbackResponses()} />;
}

const meta = preview.meta({
	decorators: [withStandardPage],
	component: ItemFeedback,
	parameters: { layout: "fullscreen" },
	args: {
		state: { status: "ready", feedback },
		responses: { responseOf: fn(), pendingResponses: new Map(), write: fn(), clear: fn() },
		reviewLink: (reviewId: string) => <a href={`#review-${reviewId}`} />,
		allFeedbackLink: <a href="#feedback" />,
	},
	argTypes: {
		state: { control: false },
		responses: { control: false },
		allFeedbackLink: { control: false },
	},
	render: (args) => <AnswerableItemFeedback {...args} />,
});

/** Each piece of feedback leads to the review that it came from. The effects of a disagreement wait behind a question. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const reviews = canvas.getAllByRole("link", { name: "Open the review" });
		await expect(reviews.map((link) => link.getAttribute("href"))).toStrictEqual(
			feedback.map(({ reviewId }) => `#review-${reviewId}`),
		);
		await expect(canvas.getByRole("link", { name: "See all your feedback" })).toHaveAttribute(
			"href",
			"#feedback",
		);
		const help = canvas.getByRole("button", { name: "What happens if I disagree?" });
		await expect(help).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(help);
		await expect(canvas.getByText(/Everyone who can read the Review/u)).toBeVisible();
		await expect(canvas.getByText(/does not repeat a point/u)).toBeVisible();
		await expect(canvas.getByText(/unless something else closed it/u)).toBeVisible();
		await userEvent.keyboard("{Enter}");
		await expect(help).toHaveAttribute("aria-expanded", "false");
		await expect(help).toHaveFocus();
	},
});

/** Anyone who sees the comment can follow its link. A reader without feedback is not told how to answer it. */
export const NoFeedback = meta.story({
	args: { state: { status: "ready", feedback: [] }, allFeedbackLink: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You have no feedback on this work")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "What happens if I disagree?" })).toBeNull();
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading your feedback on this work");
	},
});

export const LoadFailed = meta.story({
	args: {
		state: {
			status: "error",
			pending: false,
			error: { status: 500, detail: "Your feedback is temporarily unavailable." },
			onRetry,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("We could not load your feedback on this work")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /^Retry/u }));
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});

export const NarrowScreen = meta.story({
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expectReachableControls([canvas.getByRole("link", { name: "See all your feedback" })]);
		for (const answers of canvas.getAllByRole("group", {
			name: /^Your response to the feedback/u,
		})) {
			await expectReachableControls(
				within(answers).getAllByRole("button", {
					name: /Addressed|Disagree|Not applicable|Clear response/u,
				}),
			);
		}
		await expectReachableInlineLinks(canvas.getAllByRole("link", { name: "Open the review" }));
	},
});
