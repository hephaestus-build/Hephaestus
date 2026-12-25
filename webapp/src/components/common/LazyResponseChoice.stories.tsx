import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { REMOVE_COMMENT_CHOICE } from "@/components/practice-vocabulary/comment-removal";

import {
	LazyResponseChoice,
	ResponseChoiceLoadError,
	ResponseChoiceLoading,
} from "./LazyResponseChoice";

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
	render: ({ label, description }) => (
		<ResponseChoiceLoading label={label} description={description} />
	),
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText(args.label)).toBeVisible();
		await expect(canvas.queryByRole("checkbox")).toBeNull();
	},
});

/** When the code cannot load, its place says so and names the reload, because a retry cannot help. */
export const LoadError = meta.story({
	render: ({ label }) => <ResponseChoiceLoadError label={label} />,
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent(
			`“${args.label}” could not load. To use it, reload the page before you send.`,
		);
	},
});
