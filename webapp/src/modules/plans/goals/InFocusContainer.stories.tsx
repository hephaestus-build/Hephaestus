import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { storyLink } from "@/domain/learning/learning-examples";
import { combinePanelStates } from "@/lib/panel-state";

import { focusItems, goalsLink } from "./focus-examples";
import { InFocus } from "./InFocus";

const meta = preview.meta({
	component: InFocus,
	parameters: { layout: "padded" },
	args: {
		items: focusItems,
		choices: [],
		entryLink: storyLink,
		goalsLink,
		onChoose: fn(),
		onWriteGoal: fn(),
		onReached: fn(),
		onRemove: fn(),
	},
});

/** The goals arrived first. The reader cannot change them until the learning outcomes arrive. */
export const WaitingForOutcomes = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await canvas.findByText("Loading what you have in focus");
		await expect(canvas.queryByRole("button", { name: "Add to focus" })).toBeNull();
	},
});

const retryGoals = fn();
const retryOutcomes = fn();

/** One Retry asks for both the goals and the outcomes again. */
export const BothReadsFailed = meta.story({
	args: {
		items: [],
		state: { status: "error", pending: false, error: null, onRetry: retryOutcomes },
	},
	render: (args) => (
		<InFocus
			{...args}
			state={combinePanelStates([
				{ status: "error", pending: false, error: null, onRetry: retryGoals },
				args.state,
			])}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /retry/iu }));
		await expect(retryGoals).toHaveBeenCalledOnce();
		await expect(retryOutcomes).toHaveBeenCalledOnce();
	},
});
