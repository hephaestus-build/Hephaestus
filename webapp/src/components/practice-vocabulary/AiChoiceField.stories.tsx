import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { AiChoiceField } from "./AiChoiceField";

/**
 * The one account-wide AI choice. User settings and workspace setup show the same field.
 * Pass `workspace` in setup, so a card says what that workspace has not set up.
 */
const meta = preview.meta({
	component: AiChoiceField,
	args: { onChoice: fn() },
});

export const Default = meta.story({
	args: { saved: "IN_HOUSE_ONLY" },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/Workspace admins can see your choice/u)).toBeVisible();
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
