import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { thread, notes, board } from "@/stories/integrations/examples";
import { minutesBefore } from "@/stories/story-clock";
import { WorkHistory } from "./WorkHistory";

const meta = preview.meta({
	component: WorkHistory,
	parameters: { layout: "padded" },
	args: {
		provider: thread.origin.provider,
		events: [
			{ kind: "REPLIED", occurredAt: minutesBefore(1) },
			{ kind: "CREATED", occurredAt: minutesBefore(15) },
		],
	},
});
export const Conversation = meta.story();
export const Document = meta.story({
	args: {
		provider: notes.origin.provider,
		events: [
			{ kind: "REVISED", occurredAt: minutesBefore(1) },
			{ kind: "PUBLISHED", occurredAt: minutesBefore(90) },
		],
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Revised")).toAppearBefore(canvas.getByText("Published"));
	},
});
export const Board = meta.story({
	args: {
		provider: board.origin.provider,
		events: [{ kind: "SUBMITTED", occurredAt: minutesBefore(15) }],
	},
});
export const Empty = meta.story({
	args: { events: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByLabelText("Work history")).toBeNull();
	},
});
