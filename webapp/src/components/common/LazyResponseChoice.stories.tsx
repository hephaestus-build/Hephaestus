import { lazy, useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { REMOVE_COMMENT_CHOICE } from "@/components/practice-vocabulary/comment-removal";

import { Input } from "@/components/ui/input";
import { type Deferred, deferred } from "@/test/async";

import { LazyResponseChoice, ResponseChoiceBoundary } from "./LazyResponseChoice";
import type { ResponseChoiceProps } from "./ResponseChoice";

let download: Deferred<{ default: () => null }>;

/** The choice below a text field, as in the band, with code that keeps loading until a play function fails it. */
function BelowAField({ label, description }: ResponseChoiceProps) {
	const [Choice] = useState(() => lazy(async () => download.promise));
	return (
		<div className="flex flex-col gap-2.5">
			<Input aria-label="Your note" />
			<ResponseChoiceBoundary label={label} description={description}>
				<Choice />
			</ResponseChoiceBoundary>
		</div>
	);
}

const meta = preview.meta({
	component: LazyResponseChoice,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { ...REMOVE_COMMENT_CHOICE, chosen: false, onChosenChange: fn() },
	decorators: [
		(Story) => (
			<div className="max-w-2xl">
				<Story />
			</div>
		),
	],
});

/** The checkbox loads from its own code on first use. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(await canvas.findByRole("checkbox", { name: args.label }));
		await expect(args.onChosenChange).toHaveBeenCalledWith(true, expect.anything());
	},
});

/** The answer is on its way, so the choice waits with the band's other controls. */
export const Disabled = meta.story({
	args: { chosen: true, disabled: true },
	play: async ({ args, canvas }) => {
		const choice = await canvas.findByRole("checkbox", { name: args.label });
		await expect(choice).toBeChecked();
		await expect(choice).toBeDisabled();
	},
});

/** While the code loads, the words hold the place and only the box is missing, so the band does not jump. */
export const Loading = meta.story({
	beforeEach: () => {
		download = deferred();
	},
	render: (args) => <BelowAField {...args} />,
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText(args.label)).toBeVisible();
		await expect(canvas.queryByRole("checkbox")).toBeNull();
	},
});

/**
 * When the code cannot load, its place says so and names the reload, because a retry cannot help. The
 * field keeps the focus and what the reader typed.
 */
export const LoadError = meta.story({
	beforeEach: () => {
		download = deferred();
	},
	render: (args) => <BelowAField {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Your note" });
		await userEvent.type(field, "Not my change.");
		await expect(canvas.queryByRole("alert")).toBeNull();
		download.reject(new TypeError("Failed to fetch dynamically imported module"));
		await expect(await canvas.findByRole("alert")).toHaveTextContent(
			`“${args.label}” could not load. To use it, reload the page before you send.`,
		);
		await expect(field).toHaveFocus();
		await expect(field).toHaveValue("Not my change.");
	},
});
