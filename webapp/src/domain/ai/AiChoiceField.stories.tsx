import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { AiChoiceField } from "./AiChoiceField";

const meta = preview.meta({
	component: AiChoiceField,
	args: { onChoice: fn() },
});

export const Default = meta.story({
	args: { saved: "IN_HOUSE_ONLY" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("radio", { name: /^In-house Current/u })).toBeChecked();
		await userEvent.click(canvas.getByRole("radio", { name: /^Cloud/u }));
		await expect(args.onChoice).toHaveBeenCalledWith("CLOUD", expect.anything());
	},
});

/** A workspace that lacks a model for a choice still accepts the choice. */
export const InWorkspace = meta.story({
	args: {
		workspace: {
			workspaceName: "Engineering",
			aiOptions: [
				{ choice: "CLOUD", practiceReviewsReady: true, conversationReady: false, models: [] },
			],
		},
	},
});

export const Loading = meta.story({ args: { loading: true } });

export const Dark = meta.story({
	args: { saved: "IN_HOUSE_ONLY" },
	globals: { theme: "dark" },
});
