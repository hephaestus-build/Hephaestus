import { createInputController } from "@ui-sdk/react/input";
import { type ComponentProps, useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Input } from "@/components/ui/input";
import { expectFocusRing } from "@/stories/focus";
import { themeColor } from "@/stories/theme-color";

const meta = preview.meta({
	component: Input,
	parameters: { layout: "padded" },
	args: { "aria-label": "First day", onValueChange: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "First day" });
		await expect(getComputedStyle(field).borderTopColor).toBe(
			themeColor(field, "control-edge", "border-top-color"),
		);
		await userEvent.tab();
		await expectFocusRing(field);
		await userEvent.keyboard("M");
		await expect(field).toHaveValue("M");
		await expect(args.onValueChange).toHaveBeenCalledOnce();
	},
});

export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

function DateField(args: ComponentProps<typeof Input>) {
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
					args.onValueChange?.(next, details);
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
export const DateRefusesText = meta.story({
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
});
