import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { FileSelection } from "./FileSelection";

const url = "https://www.figma.com/design/abc123/Payment?node-id=6-7";
const meta = preview.meta({
	component: FileSelection,
	args: { check: { status: "idle" }, onChange: fn(), onCheck: fn(), onInclude: fn() },
});
export const Empty = meta.story({});
export const Checking = meta.story({ args: { check: { status: "checking" } } });
export const Denied = meta.story({
	args: {
		check: {
			status: "error",
			message:
				"Figma could not open this file. Check the link and the account that connected Figma.",
		},
	},
});
export const InvalidLink = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.type(
			canvas.getByRole("textbox"),
			"https://www.figma.com.example/design/abc123/Payment",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Check files" }));
		await expect(canvas.getByText(/Paste a Figma/u)).toBeVisible();
		await expect(args.onCheck).not.toHaveBeenCalled();
	},
});
export const CheckOnly = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.type(canvas.getByRole("textbox"), url);
		await userEvent.click(canvas.getByRole("button", { name: "Check files" }));
		await expect(args.onCheck).toHaveBeenCalledWith("file:abc123");
		await expect(args.onInclude).not.toHaveBeenCalled();
	},
});
const checked = { status: "checked", scope: "file:abc123", name: "Payment", files: 1 } as const;
export const Workspace = meta.story({
	args: { check: checked },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.type(canvas.getByRole("textbox"), url);
		await expect(canvas.getByRole("radio", { name: /Everyone/u })).toBeChecked();
		await expect(canvas.getByText(/every reader is a workspace member/u)).toBeVisible();
		await expect(
			canvas.getByText(/public repositories, Slack channels with guests/u),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Include file" }));
		await expect(args.onInclude).toHaveBeenCalledWith("file:abc123", true);
	},
});
export const ConfirmedMembers = meta.story({
	args: { check: checked },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.type(canvas.getByRole("textbox"), url);
		await userEvent.click(canvas.getByRole("radio", { name: /Only members/u }));
		await userEvent.click(canvas.getByRole("button", { name: "Include file" }));
		await expect(args.onInclude).toHaveBeenCalledWith("file:abc123", false);
	},
});
/** After a confirmation of the sign-in, the form starts from the choice that the admin made. */
export const KeptChoice = meta.story({
	args: { check: checked, initial: { scope: "file:abc123", workspaceVisible: false } },
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.getByRole("textbox")).toHaveValue("https://www.figma.com/file/abc123");
		await expect(canvas.getByRole("radio", { name: /Only members/u })).toBeChecked();
		await userEvent.click(canvas.getByRole("button", { name: "Include file" }));
		await expect(args.onInclude).toHaveBeenCalledWith("file:abc123", false);
	},
});
export const NoFiles = meta.story({
	args: { check: { ...checked, scope: "folder:1342", files: 0 } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox"), "1342");
		await expect(canvas.queryByRole("button", { name: "Include folder" })).not.toBeInTheDocument();
	},
});
export const Saving = meta.story({
	args: { check: { ...checked, pending: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox"), url);
	},
});
export const AlreadyIncluded = meta.story({
	args: { check: { ...checked, error: "This file is already included." } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.type(canvas.getByRole("textbox"), url);
	},
});
