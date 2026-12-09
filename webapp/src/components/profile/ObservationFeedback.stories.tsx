import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { ownFeedback } from "@/stories/practice-detail-story-mock-data";
import { daysBefore } from "@/stories/story-clock";

import { ObservationFeedback } from "./ObservationFeedback";

const COMMENT_URL = "https://github.com/acme/checkout/pull/902#discussion_r1";

const onWork = ownFeedback("00000000-0000-4000-8000-0000000005a1", {
	copies: [
		{
			id: "00000000-0000-4000-8000-0000000005b1",
			kind: "LINE_NOTE",
			externalUrl: COMMENT_URL,
			postedAt: daysBefore(2),
		},
	],
});
const onPage = ownFeedback("00000000-0000-4000-8000-0000000005a2", {
	destination: "PRACTICE_PAGE",
});
const inConversation = ownFeedback("00000000-0000-4000-8000-0000000005a3", {
	destination: "CONVERSATION",
});

const meta = preview.meta({
	component: ObservationFeedback,
	args: {
		feedback: [onWork, onPage, inConversation],
		links: {
			practicePage: (feedbackId) => <a href={`#feedback-${feedbackId}`} />,
			conversation: <a href="#conversation" />,
		},
	},
	argTypes: { links: { control: false } },
	tags: ["autodocs"],
});

/** Delivered feedback at each destination, each with the way to read it where it is. */
export const WithdrawnFromTheObservation = meta.story({
	args: { feedback: [{ ...onWork, withdrawn: true, copies: [] }] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: "Feedback from this observation" })).toBeNull();
	},
});

export const EditedFromTheObservation = meta.story({
	args: { feedback: [{ ...onWork, state: "REPLACED", copies: [] }] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: "Feedback from this observation" })).toBeNull();
	},
});

export const Delivered = meta.story({
	play: async ({ canvas }) => {
		const pieces = within(canvas.getByRole("list", { name: "Feedback from this observation" }))
			.getAllByRole("listitem")
			.map((piece) => within(piece));
		await expect(pieces).toHaveLength(3);
		const [work, page, conversation] = pieces;
		for (const piece of pieces) {
			await expect(piece.getByText(/^Delivered /u)).toBeVisible();
		}
		await expect(work?.getByText("On the work")).toBeVisible();
		await expect(
			work?.getByRole("link", { name: /Read the comment on the work/u }),
		).toHaveAttribute("href", COMMENT_URL);
		await expect(
			page?.getByRole("link", { name: "Read it on this practice’s Feedback tab" }),
		).toHaveAttribute("href", `#feedback-${onPage.id}`);
		await expect(
			conversation?.getByRole("link", { name: "Read it in your conversation" }),
		).toHaveAttribute("href", "#conversation");
	},
});

/**
 * A newer server can deliver to a place that this version does not know. The piece shows that it was
 * delivered, with no link to a place that it may not be.
 */
export const UnknownDestination = meta.story({
	args: {
		feedback: [ownFeedback("00000000-0000-4000-8000-0000000005a4", { destination: "EMAIL" })],
	},
	play: async ({ canvas }) => {
		const piece = within(canvas.getByRole("listitem"));
		await expect(piece.getByText(/^Delivered /u)).toBeVisible();
		await expect(piece.queryByRole("link")).toBeNull();
	},
});

/**
 * Feedback that did not reach the reader is not shown: an observation with only such feedback draws
 * no block, as one that gave none.
 */
export const NotDelivered = meta.story({
	args: {
		feedback: [
			{ ...onPage, state: "READY", deliveredAt: undefined },
			{ ...inConversation, state: "WITHHELD", deliveredAt: undefined },
			ownFeedback("00000000-0000-4000-8000-0000000005a4", {
				destination: "PRACTICE_PAGE",
				state: "UNCONFIRMED",
				deliveredAt: undefined,
			}),
			ownFeedback("00000000-0000-4000-8000-0000000005a5", {
				state: "FAILED",
				deliveredAt: undefined,
			}),
			{
				...onWork,
				id: "00000000-0000-4000-8000-0000000005a6",
				state: "REPLACED",
				deliveredAt: undefined,
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

/** A confirmed copy is visible while the rest of the delivery remains unconfirmed. */
export const PartlyDelivered = meta.story({
	args: { feedback: [{ ...onWork, state: "UNCONFIRMED" }] },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Part of this feedback appeared on the work. The rest is not confirmed yet.",
			),
		).toBeVisible();
		await expect(canvas.getByText(/^First appeared /u)).toBeVisible();
		await expect(
			canvas.getByRole("link", { name: /Read the comment on the work/u }),
		).toHaveAttribute("href", COMMENT_URL);
	},
});

/** An observation that gave no feedback draws no block at all, not an empty list. */
export const Empty = meta.story({
	args: { feedback: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});
