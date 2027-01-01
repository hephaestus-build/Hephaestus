import { expect, fn } from "storybook/test";

import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";

import { boardInsights, month } from "@/stories/figjam-boards";
import { BoardNumbers } from "./BoardNumbers";

const meta = preview.meta({
	component: BoardNumbers,
	parameters: { layout: "padded" },
	args: { state: { status: "ready", insights: boardInsights }, span: month },
});

/** The reader's own boards, how often they submitted them, and the notes on them. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("that you submitted")).toBeVisible();
		await expect(canvas.getByText("73")).toBeVisible();
	},
});

/** All of the history has no days to draw. */
export const AllTime = meta.story({ args: { span: undefined } });

export const NoBoards = meta.story({
	args: {
		state: {
			status: "ready",
			insights: {
				...boardInsights,
				boards: { count: 0, query: "" },
				submissions: 0,
				stickies: 0,
				days: [],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Boards")).toBeVisible();
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const Failed = meta.story({
	args: {
		state: { status: "error", error: new Error("Failed"), pending: false, onRetry: fn() },
	},
});

/** At 320 CSS pixels the numbers stack. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async () => {
		await expectNoPageOverflow();
	},
});
