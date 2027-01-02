import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Stateful } from "@/stories/stateful";

import type { EntryFieldsProps } from "@/modules/learning/entry/entry-text";
import { exampleEntry } from "@/modules/learning/entry/learning-examples";
import { ActivityFields } from "./ActivityFields";

const meta = preview.meta({
	component: ActivityFields,
	parameters: { layout: "padded" },
	decorators: [
		(Story) => (
			<div className="flex flex-col gap-6">
				<Story />
			</div>
		),
	],
	render: (args: EntryFieldsProps) => (
		<Stateful initial={args.value}>
			{(value, setValue) => (
				<ActivityFields
					{...args}
					value={value}
					onChange={(next) => {
						args.onChange(next);
						setValue(next);
					}}
				/>
			)}
		</Stateful>
	),
	args: {
		id: "activity",
		value: exampleEntry("break-your-code-and-watch-the-test"),
		onChange: fn(),
		errors: {},
	},
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const minutes = canvas.getByRole("textbox", { name: "Minutes (optional)" });
		await userEvent.clear(minutes);
		await expect(args.onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ minutes: null }),
		);
		await userEvent.type(minutes, "25");
		await expect(args.onChange).toHaveBeenLastCalledWith(expect.objectContaining({ minutes: 25 }));
		await userEvent.clear(canvas.getByRole("textbox", { name: "Done when" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(
			expect.objectContaining({ doneWhen: null }),
		);
	},
});

/** Each message stands beside its field. */
export const WithProblems = meta.story({
	args: {
		value: { ...exampleEntry("break-your-code-and-watch-the-test"), doneWhen: null, minutes: 2000 },
		errors: {
			doneWhen: "Say how someone notices that it worked.",
			minutes: "Enter whole minutes from 1 to 600, or leave it empty.",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Done when" })).toHaveAccessibleDescription(
			expect.stringContaining("Say how someone notices that it worked."),
		);
		await expect(canvas.getByRole("textbox", { name: "Minutes (optional)" })).toBeInvalid();
	},
});
