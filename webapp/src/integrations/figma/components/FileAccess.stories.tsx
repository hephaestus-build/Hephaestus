import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { FileAccess } from "./FileAccess";

const meta = preview.meta({
	component: FileAccess,
	args: { onStart: fn(), onConfirm: fn(), onRevoke: fn() },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByText("Open a restricted Figma file"));
	},
});
export const Empty = meta.story({});
export const Checking = meta.story({ args: { pending: "confirm" } });
export const Authorizing = meta.story({ args: { pending: "authorize" } });
export const Removing = meta.story({ args: { pending: "revoke" } });
export const Denied = meta.story({
	args: { error: "We could not confirm your access to this file in this workspace." },
});
export const Confirm = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByText("Open a restricted Figma file"));
		await userEvent.type(
			canvas.getByRole("textbox"),
			"https://www.figma.com/board/abc123/Plan?node-id=4-2",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Confirm file access" }));
		await expect(args.onConfirm).toHaveBeenCalledWith("abc123");
	},
});
export const Invalid = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByText("Open a restricted Figma file"));
		await userEvent.click(canvas.getByRole("button", { name: "Confirm file access" }));
		await expect(canvas.getByText(/Paste a Figma/u)).toBeVisible();
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});
