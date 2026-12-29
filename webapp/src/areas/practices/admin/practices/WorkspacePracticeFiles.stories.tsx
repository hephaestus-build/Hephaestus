import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { WorkspacePracticeFiles } from "./WorkspacePracticeFiles";

const source = "export async function review() {\n  return checkVerificationSteps();\n}";
const meta = preview.meta({
	component: WorkspacePracticeFiles,
	parameters: { layout: "padded" },
	args: {
		files: {
			"workflow/workflow.ts": source,
			"practice.md": "Give the reviewer steps they can run.",
		},
	},
});

export const ReadFiles = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("workflow/workflow.ts", { exact: true })[0]).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Edit file" })).toBeNull();
	},
});

export const SaveDraft = meta.story({
	args: { onSave: fn(async () => true) },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit file" }));
		const field = canvas.getByRole("textbox", { name: "workflow/workflow.ts" });
		await userEvent.clear(field);
		await userEvent.type(field, "export const test = true;");
		await userEvent.click(canvas.getByRole("button", { name: "Save draft" }));
		await expect(args.onSave).toHaveBeenCalledWith(
			"workflow/workflow.ts",
			"export const test = true;",
		);
	},
});
