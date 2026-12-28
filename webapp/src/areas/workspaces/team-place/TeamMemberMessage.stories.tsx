import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { DELETED_QUESTION, FORMER_MEMBER, QUESTION, YOU } from "./fixtures";
import { TeamMemberMessage } from "./TeamMemberMessage";

const meta = preview.meta({
	component: TeamMemberMessage,
	parameters: { layout: "padded" },
	args: { message: QUESTION },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
});

/** A teammate's question, under that teammate's own name. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Alan Turing")).toBeVisible();
		await expect(canvas.getByText(/Which user need/u)).toBeVisible();
		await expect(canvas.queryByText("AI", { exact: true })).toBeNull();
	},
});

/** The signed-in member's own message carries their name, as every teammate sees it. */
export const OwnMessage = meta.story({
	args: { message: { ...QUESTION, author: YOU } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Ada Lovelace")).toBeVisible();
	},
});

/** A member who left the team keeps their name on their message. */
export const FormerMember = meta.story({
	args: { message: { ...QUESTION, author: FORMER_MEMBER } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Grace Hopper")).toBeVisible();
		await expect(canvas.queryByText("Former member")).toBeNull();
		await expect(canvas.getByText(/Which user need/u)).toBeVisible();
	},
});

/** A member deleted their message: one fixed line, with no name and no avatar. */
export const Deleted = meta.story({
	args: { message: DELETED_QUESTION },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("This message was removed")).toBeVisible();
		await expect(canvas.queryByText("Former member")).toBeNull();
		await expect(canvas.queryByText("Alan Turing")).toBeNull();
		await expect(canvasElement.querySelector("[data-slot='avatar'], img")).toBeNull();
	},
});

/** The team sees that the answer is pending. No queue position is available. */
export const WaitingForAnswer = meta.story({
	args: { message: { ...QUESTION, answerState: "WAITING" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Hephaestus has not answered yet/u)).toBeVisible();
	},
});

/** The question stays in the discussion when Hephaestus cannot answer it. */
export const NotAnswered = meta.story({
	args: { message: { ...QUESTION, answerState: "NOT_ANSWERED" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Which user need/u)).toBeVisible();
		await expect(canvas.getByText("Hephaestus did not answer this question.")).toBeVisible();
	},
});
