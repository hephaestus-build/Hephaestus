import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { pending } from "@/test/async";

import { AddEntryForm } from "./AddEntryForm";

const meta = preview.meta({
	component: AddEntryForm,
	parameters: { layout: "padded" },
	args: {
		noun: "repository",
		example: "octocat/hello-world",
		onAdd: fn(async (): Promise<string | undefined> => undefined),
	},
});

/** A full name has an owner and a name. After the addition the field is empty again. */
export const Default = meta.story({
	play: async ({ canvas, args }) => {
		const field = canvas.getByRole("textbox", { name: "Add a repository" });
		const add = canvas.getByRole("button", { name: "Add repository" });
		await userEvent.type(field, "hello-world");
		await expect(add).toBeDisabled();
		await userEvent.clear(field);
		await userEvent.type(field, " octocat/hello-world {Enter}");
		await expect(args.onAdd).toHaveBeenCalledWith("octocat/hello-world");
		await expect(field).toHaveValue("");
	},
});

/** The name stays, so that the admin can correct it. */
export const Refused = meta.story({
	args: {
		onAdd: fn(async () => "GitHub does not show a repository with this name to this connection."),
	},
	play: async ({ canvas }) => {
		const field = canvas.getByRole("textbox", { name: "Add a repository" });
		await userEvent.type(field, "octocat/missing{Enter}");
		await expect(
			await canvas.findByText(
				"GitHub does not show a repository with this name to this connection.",
			),
		).toBeVisible();
		await expect(field).toHaveValue("octocat/missing");
	},
});

export const Adding = meta.story({
	args: { onAdd: fn(async () => pending<string>()) },
	play: async ({ canvas }) => {
		await userEvent.type(
			canvas.getByRole("textbox", { name: "Add a repository" }),
			"octocat/hello-world{Enter}",
		);
		await expect(canvas.getByRole("button", { name: "Adding…" })).toBeDisabled();
	},
});

export const OnAPhone = meta.story({
	// The level that hosts the form pads it, and the button's box reaches past the field by a few pixels.
	decorators: [
		(Story) => (
			<div className="p-4">
				<Story />
			</div>
		),
	],
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
