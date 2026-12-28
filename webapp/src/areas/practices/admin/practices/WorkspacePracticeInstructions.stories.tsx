import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspacePracticeInstructions } from "./WorkspacePracticeInstructions";

const meta = preview.meta({
	component: WorkspacePracticeInstructions,
	parameters: { layout: "padded" },
	args: {
		instructions: "Check that the change gives reviewers steps to verify it.",
		pending: false,
		onSave: fn(async () => true),
	},
});

export const Edit = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit instructions" }));
		const field = canvas.getByRole("textbox", { name: "Instructions" });
		await userEvent.clear(field);
		await userEvent.type(field, "Check that a reviewer can run the steps.");
		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
		await expect(args.onSave).toHaveBeenCalledWith("Check that a reviewer can run the steps.");
		await expect(canvas.queryByRole("textbox", { name: "Instructions" })).toBeNull();
	},
});

export const FailedSave = meta.story({
	args: { onSave: fn(async () => false) },
	globals: { viewport: { value: "phone390" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit instructions" }));
		const field = canvas.getByRole("textbox", { name: "Instructions" });
		await userEvent.type(field, " Ask for a command.");
		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
		await expect(field).toHaveValue(
			"Check that the change gives reviewers steps to verify it. Ask for a command.",
		);
	},
});
