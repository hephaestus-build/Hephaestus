import type { ComponentProps } from "react";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	expectNoPageOverflow,
	expectReachableControls,
	expectReachableInlineLinks,
} from "@/stories/reflow";

import { useStoryFeedbackResponses } from "@/app/feedback-ratings-example";
import { ADMINS_CAN_READ } from "@/domain/feedback/FeedbackResponseForm";
import { REMOVE_COMMENT_CHOICE } from "@/domain/items/comment-removal";
import { REVIEW_READERS_CAN_READ } from "@/domain/reviews/dispute-readers";
import type { FeedbackResponseControls } from "@/modules/mentoring/conversations/feedback-response";
import { detailFeedback, ownFeedback } from "@/stories/own-feedback-examples";
import { daysBefore } from "@/stories/story-clock";
import { expectGenuinelyDisabled } from "@/test/controls";

import { OwnFeedbackList } from "./OwnFeedbackList";

function Answerable({
	pending = false,
	onWrite,
	...props
}: ComponentProps<typeof OwnFeedbackList> & {
	pending?: boolean;
	/** Sees each write that the story's responses then hold. */
	onWrite?: FeedbackResponseControls["write"];
}) {
	const responses = useStoryFeedbackResponses({ pending });
	const write: FeedbackResponseControls["write"] = async (...answer) => {
		void onWrite?.(...answer);
		return responses.write(...answer);
	};
	return <OwnFeedbackList {...props} responses={{ ...responses, write }} />;
}

const ratedHelpful = {
	...detailFeedback,
	response: { usefulness: "HELPFUL", adminsMayRead: true, createdAt: daysBefore(1) },
} satisfies ComponentProps<typeof OwnFeedbackList>["feedback"][number];

const meta = preview.meta({
	component: OwnFeedbackList,
	parameters: { layout: "padded" },
	args: { feedback: [ratedHelpful] },
	render: (args) => <Answerable {...args} />,
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("On the work")).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: /^Read feedback comment 1(?: \(opens in a new tab\))?$/u }),
		).toHaveAttribute("href", detailFeedback.copies[0]?.externalUrl);
		await expect(
			canvas.getByRole("link", { name: /^Read feedback comment 2(?: \(opens in a new tab\))?$/u }),
		).toHaveAttribute("href", detailFeedback.copies[1]?.externalUrl);
		const response = canvas.getByRole("group", {
			name: "Your response to the feedback on the work",
		});
		await expect(
			within(response)
				.getAllByRole("button")
				.map((button) => button.textContent),
		).toStrictEqual(["Addressed", "Disagree", "Not applicable"]);
		await expect(canvas.getByRole("button", { name: "Clear response" })).toBeVisible();
		await expect(canvas.getByText("Helpful")).toBeVisible();
		await expect(canvas.queryByRole("textbox")).toBeNull();
	},
});

/**
 * Feedback that never reached the reader is not listed: a withheld, awaiting, rejected or failed
 * piece is not shown as posted on the work, even with a recorded comment link.
 */
export const OnlyDeliveredFeedback = meta.story({
	args: {
		feedback: [
			ratedHelpful,
			...(["WITHHELD", "AWAITING_APPROVAL", "REJECTED", "FAILED"] as const).map((state, index) =>
				ownFeedback(`00000000-0000-4000-8000-0000000006a${index}`, {
					state,
					deliveredAt: undefined,
					copies: detailFeedback.copies,
				}),
			),
		],
	},
	play: async ({ canvas }) => {
		const list = canvas.getByRole("list", { name: "Your feedback" });
		await expect(list.querySelectorAll(":scope > li")).toHaveLength(1);
		await expect(canvas.getAllByText("On the work")).toHaveLength(1);
	},
});

/** Nothing reached the reader: no list at all, not an empty one. */
export const NothingDelivered = meta.story({
	args: {
		feedback: [
			ownFeedback("00000000-0000-4000-8000-0000000006b0", {
				state: "WITHHELD",
				deliveredAt: undefined,
			}),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: "Your feedback" })).toBeNull();
	},
});

export const RecordsAResponse = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Addressed" }));
		const field = canvas.getByRole("textbox", { name: "Anything to add?" });
		await expect(field).not.toBeRequired();
		await userEvent.click(canvas.getByRole("button", { name: "Save response" }));
		await expect(canvas.getByRole("button", { name: "Addressed" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await expect(canvas.getByText("Helpful")).toBeVisible();
		await expect(canvas.queryByRole("textbox")).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Not applicable" }));
		await userEvent.click(canvas.getByRole("textbox", { name: "Anything to add?" }));
		await userEvent.paste("Adopted in the follow-up.");
		await userEvent.click(canvas.getByRole("button", { name: "Save response" }));
		await expect(canvas.getByRole("button", { name: "Not applicable" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await expect(canvas.getByText("Adopted in the follow-up.")).toBeVisible();
		await expect(canvas.getByText("Helpful")).toBeVisible();
	},
});

/** A disagreement's reason is optional, and everyone who reads the Review reads it. */
export const DisagreementWithAReason = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disagree" }));
		const field = canvas.getByRole("textbox", { name: "Why do you disagree?" });
		await expect(field).not.toBeRequired();
		await expect(canvas.getByText(new RegExp(REVIEW_READERS_CAN_READ, "u"))).toBeVisible();
		await expect(canvas.queryByText(new RegExp(ADMINS_CAN_READ, "u"))).toBeNull();
		await userEvent.click(field);
		await userEvent.paste("The value is derived, not chosen.");
		await userEvent.click(canvas.getByRole("button", { name: "Save disagreement" }));
		await expect(canvas.getByRole("button", { name: "Disagree" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await expect(canvas.getByText("The value is derived, not chosen.")).toBeVisible();
		await expect(canvas.getByText("Helpful")).toBeVisible();
	},
});

/** An answer from before admins could read answers: a change keeps it closed, so nothing says that they can. */
export const AnswerClosedToAdmins = meta.story({
	args: {
		feedback: [{ ...ratedHelpful, response: { ...ratedHelpful.response, adminsMayRead: false } }],
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText(/workspace admins can read/u)).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Not applicable" }));
		await expect(canvas.getByRole("textbox", { name: "Anything to add?" })).toBeVisible();
		await expect(canvas.queryByText(ADMINS_CAN_READ)).toBeNull();
	},
});

const removalWrite = fn<FeedbackResponseControls["write"]>();

/** The comments are on the work, so the reader can also choose to remove them. */
export const DisagreementThatRemovesTheComment = meta.story({
	render: (args) => <Answerable {...args} onWrite={removalWrite} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disagree" }));
		const choice = await canvas.findByRole("checkbox", { name: REMOVE_COMMENT_CHOICE.label });
		await expect(choice).not.toBeChecked();
		await userEvent.click(choice);
		await expect(choice).toBeChecked();
		await userEvent.click(canvas.getByRole("button", { name: "Disagree and remove" }));
		await expect(canvas.getByRole("button", { name: "Disagree" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await expect(removalWrite).toHaveBeenCalledWith(detailFeedback.id, ratedHelpful.response, {
			resolution: "DISAGREE",
			comment: undefined,
			removeComment: true,
		});
	},
});

export const ClearResponse = meta.story({
	args: {
		feedback: [
			{
				...detailFeedback,
				response: {
					usefulness: "HELPFUL",
					resolution: "ADDRESSED",
					comment: "Split the change into two commits.",
					createdAt: daysBefore(1),
				},
			},
		],
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("button", { name: "Addressed" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await expect(canvas.getByText("Split the change into two commits.")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Clear response" }));
		await expect(canvas.getByRole("button", { name: "Addressed" })).toHaveAttribute(
			"aria-pressed",
			"false",
		);
		await expect(canvas.queryByText("Helpful")).toBeNull();
		await expect(canvas.queryByText("Split the change into two commits.")).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Clear response" })).toBeNull();
	},
});

export const ResponsePending = meta.story({
	render: (args) => <Answerable {...args} pending />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Not applicable" }));
		await userEvent.click(canvas.getByRole("button", { name: "Save response" }));
		const response = canvas.getByRole("group", {
			name: "Your response to the feedback on the work",
		});
		await expect(within(response).getByRole("button", { name: "Not applicable" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		// The answers keep focus while the write runs, so the group ignores presses instead.
		for (const button of within(response).getAllByRole("button")) {
			await expect(button).toHaveAttribute("aria-disabled", "true");
		}
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: "Clear response" }));
	},
});

export const SeveralPieces = meta.story({
	args: {
		feedback: [
			ratedHelpful,
			ownFeedback("00000000-0000-0000-0000-0000000001d1", { destination: "PRACTICE_PAGE" }),
		],
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByRole("group", { name: /^Your response to the feedback/u }),
		).toHaveLength(2);
		await expect(canvas.getAllByRole("link")).toHaveLength(2);
	},
});

export const ReadOnly = meta.story({
	render: (args) => <OwnFeedbackList {...args} />,
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("link")).toHaveLength(2);
		await expect(canvas.queryByRole("group")).toBeNull();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Empty = meta.story({
	args: { feedback: [] },
	play: async ({ canvasElement }) => {
		await expect(canvasElement.querySelector("ul")).toBeNull();
	},
});

export const Reflow = meta.story({
	...Default.input,
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expectReachableInlineLinks(
			canvas.getAllByRole("link", { name: /^Read feedback comment/u }),
		);
		const response = within(
			canvas.getByRole("group", { name: "Your response to the feedback on the work" }),
		);
		await expectReachableControls([
			...["Addressed", "Disagree", "Not applicable"].map((name) =>
				response.getByRole("button", { name }),
			),
			canvas.getByRole("button", { name: "Clear response" }),
		]);
	},
});
