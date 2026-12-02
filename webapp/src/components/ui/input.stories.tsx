import type { Meta, StoryObj } from "@storybook/react-vite";
import { createInputController } from "@ui-sdk/react/input";
import { useState } from "react";
import { expect, fn } from "storybook/test";

import { Input } from "@/components/ui/input";

const meta = {
	component: Input,
	parameters: { layout: "padded" },
	args: { "aria-label": "First day", onValueChange: fn() },
} satisfies Meta<typeof Input>;

export default meta;
type Story = StoryObj<typeof meta>;

export const Default: Story = {};

function DateField(args: Story["args"]) {
	const [controller] = useState(createInputController);
	const [value, setValue] = useState("");
	return (
		<>
			<Input
				{...args}
				type="date"
				controller={controller}
				value={value}
				onValueChange={(next, details) => {
					args?.onValueChange?.(next, details);
					setValue(next);
				}}
			/>
			<button
				type="button"
				onClick={() => {
					controller.setValue("Changed by a page tool");
				}}
			>
				Ask for text
			</button>
			<button
				type="button"
				onClick={() => {
					controller.setValue("2026-03-01");
				}}
			>
				Ask for a day
			</button>
		</>
	);
}

/** A date field refuses text that is not a day, as the browser would empty it; a day it takes. */
export const DateRefusesText: Story = {
	render: (args) => <DateField {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByLabelText("First day");
		await userEvent.click(canvas.getByRole("button", { name: "Ask for text" }));
		await expect(args.onValueChange).not.toHaveBeenCalled();
		await expect(field).toHaveValue("");
		await userEvent.click(canvas.getByRole("button", { name: "Ask for a day" }));
		await expect(args.onValueChange).toHaveBeenCalledOnce();
		await expect(field).toHaveValue("2026-03-01");
	},
};
