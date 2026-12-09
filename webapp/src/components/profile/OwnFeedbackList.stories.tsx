import type { ComponentProps } from "react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { FeedbackFlagActionProps } from "@/components/practice-vocabulary/FeedbackFlagAction";
import {
	flagReadersError,
	flagReadersLoading,
	flagSent,
	noFlagReaders,
	openFlag,
} from "@/stories/feedback-flag-states";
import {
	expectNoPageOverflow,
	expectReachableControls,
	expectReachableInlineLinks,
} from "@/stories/reflow";

import { useStoryFeedbackResponses } from "@/stories/feedback-ratings";
import { detailFeedback, ownFeedback } from "@/stories/practice-detail-story-mock-data";
import { daysBefore } from "@/stories/story-clock";
import { expectGenuinelyDisabled } from "@/test/controls";

import { OwnFeedbackList } from "./OwnFeedbackList";

function Answerable({
	pending = false,
	flag,
	...props
}: ComponentProps<typeof OwnFeedbackList> & { pending?: boolean; flag?: FeedbackFlagActionProps }) {
	const responses = useStoryFeedbackResponses({ pending });
	return <OwnFeedbackList {...props} responses={{ ...responses, flagProps: () => flag }} />;
}

const ratedHelpful = {
	...detailFeedback,
	response: { usefulness: "HELPFUL", createdAt: daysBefore(1) },
} satisfies ComponentProps<typeof OwnFeedbackList>["feedback"][number];

const meta = preview.meta({
	component: OwnFeedbackList,
	tags: ["autodocs"],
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
		).toStrictEqual(["Addressed", "Disagree", "Not applicable", "Clear response"]);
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
		await userEvent.click(canvas.getByRole("button", { name: "Skip" }));
		await expect(canvas.getByRole("button", { name: "Addressed" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await expect(canvas.getByText("Helpful")).toBeVisible();
		await expect(canvas.queryByRole("textbox")).toBeNull();

		await userEvent.click(canvas.getByRole("button", { name: "Not applicable" }));
		await userEvent.type(
			canvas.getByRole("textbox", { name: "Anything to add?" }),
			"Adopted in the follow-up.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		await expect(canvas.getByRole("button", { name: "Not applicable" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await expect(canvas.getByText("Adopted in the follow-up.")).toBeVisible();
		await expect(canvas.getByText("Helpful")).toBeVisible();
	},
});

/** A disagreement's reason is optional and the reader's alone: the field asks for nothing. */
export const DisagreementWithAReason = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Disagree" }));
		const field = canvas.getByRole("textbox", { name: "Why do you disagree?" });
		await expect(field).not.toBeRequired();
		await expect(field).not.toHaveAccessibleDescription(/admin/u);
		await userEvent.type(field, "The value is derived, not chosen.");
		await userEvent.click(canvas.getByRole("button", { name: "Send" }));
		await expect(canvas.getByRole("button", { name: "Disagree" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		await expect(canvas.getByText("The value is derived, not chosen.")).toBeVisible();
		await expect(canvas.getByText("Helpful")).toBeVisible();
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
		await userEvent.click(canvas.getByRole("button", { name: "Skip" }));
		const response = canvas.getByRole("group", {
			name: "Your response to the feedback on the work",
		});
		await expect(within(response).getByRole("button", { name: "Not applicable" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
		for (const button of within(response).getAllByRole("button")) {
			await expectGenuinelyDisabled(button);
		}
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
		await expectReachableControls(
			["Addressed", "Disagree", "Not applicable", "Clear response"].map((name) =>
				response.getByRole("button", { name }),
			),
		);
	},
});

export const FlagReadersLoading = meta.story({
	render: (args) => <Answerable {...args} flag={flagReadersLoading} />,
});

export const FlagReadersError = meta.story({
	render: (args) => <Answerable {...args} flag={flagReadersError} />,
});

export const NoFlagReaders = meta.story({
	render: (args) => <Answerable {...args} flag={noFlagReaders} />,
});

export const FlagSent = meta.story({
	render: (args) => <Answerable {...args} flag={flagSent} />,
});

export const WithdrawnFlag = meta.story({
	render: (args) => <Answerable {...args} flag={{ ...openFlag, open: false }} />,
});

export const WithdrawnFeedbackWithAFlag = meta.story({
	args: { feedback: [{ ...ratedHelpful, withdrawn: true, copies: [] }] },
	render: (args) => <Answerable {...args} flag={{ ...flagSent, withdrawn: true }} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This feedback was withdrawn.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Withdraw flag" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Disagree" })).toBeNull();
	},
});

export const EditedFeedbackWithAFlag = meta.story({
	args: { feedback: [{ ...ratedHelpful, state: "REPLACED", response: undefined, copies: [] }] },
	render: (args) => <Answerable {...args} flag={flagSent} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This feedback was edited.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Withdraw flag" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Disagree" })).toBeNull();
	},
});

export const ReplacedPracticePageFeedbackWithAFlag = meta.story({
	args: {
		feedback: [
			{
				...ratedHelpful,
				destination: "PRACTICE_PAGE",
				state: "REPLACED",
				response: undefined,
				copies: [],
			},
		],
	},
	render: (args) => <Answerable {...args} flag={flagSent} />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Newer feedback replaced this feedback.")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Withdraw flag" })).toBeVisible();
	},
});
