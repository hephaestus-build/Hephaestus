import { createInputController } from "@ui-sdk/react/input";
import { type ComponentProps, useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Field, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import { contrastRatio } from "@/stories/contrast";
import { expectFocusRing } from "@/stories/focus";
import { themeColor } from "@/stories/theme-color";

const meta = preview.meta({
	component: Input,
	parameters: {
		layout: "padded",
	},
	args: {
		placeholder: "Atlas",
		disabled: false,
		readOnly: false,
		required: false,
		onValueChange: fn(),
	},
	render: (args) => (
		<Field className="max-w-sm">
			<FieldLabel>Project name</FieldLabel>
			<Input {...args} />
		</Field>
	),
});

/** Type a project name. A read-only field still lets you select and copy it. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Project name" });
		await expect(field).toHaveAttribute("placeholder", args.placeholder);
		await expect(getComputedStyle(field).borderTopColor).toBe(
			themeColor(field, "control-edge", "border-top-color"),
		);
		await expect(
			contrastRatio(getComputedStyle(field).borderTopColor, themeColor(field, "background")),
		).toBeGreaterThanOrEqual(3);
		await expect(getComputedStyle(field).borderBottomColor).toBe(
			getComputedStyle(field).borderTopColor,
		);
		await expect(getComputedStyle(field).boxShadow).not.toContain("inset");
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
				aria-label="First day"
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

/** The controller rejects an invalid date before the browser can erase the value. */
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

/** A read-only value can still receive focus for copying. */
export const ReadOnly = meta.story({
	args: { readOnly: true, defaultValue: "Atlas" },
	play: async ({ args, canvas, userEvent }) => {
		const input = canvas.getByRole("textbox");
		await userEvent.tab();
		await expect(input).toHaveFocus();
		await userEvent.keyboard("x");
		await expect(input).toHaveValue("Atlas");
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** A disabled field leaves the tab order. Use readOnly when people still need to copy the value. */
export const Disabled = meta.story({
	args: { disabled: true, defaultValue: "Atlas" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox")).toBeDisabled();
	},
});
