import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { withStandardPage } from "@/stories/decorators";
import { pending } from "@/test/async";

import { CopyMarkdownButton } from "./CopyMarkdownButton";

const meta = preview.meta({
	component: CopyMarkdownButton,
	decorators: [withStandardPage],
	tags: ["autodocs"],
	args: {
		onCopy: fn(async () => {
			/* copied at once */
		}),
	},
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Copy as Markdown" }));
		await expect(args.onCopy).toHaveBeenCalledOnce();
		await expect(canvas.getByRole("button", { name: "Copy as Markdown" })).toBeEnabled();
	},
});

/** While the rest of a long range is read, the button says so and cannot be pressed twice. */
export const Copying = meta.story({
	args: {
		// Still reading the remaining pages.
		onCopy: fn(async (): Promise<void> => pending()),
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Copy as Markdown" }));
		await expect(canvas.getByRole("button", { name: "Copying…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(args.onCopy).toHaveBeenCalledOnce();
	},
});
