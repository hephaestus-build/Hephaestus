import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { NumberInput, NumberInputControl } from "@/components/ui/number-input";
import { expectFocusRing } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";
import { expectInvalidFieldBorder } from "@/test/controls";

/**
 * A spin button (APG), on a native text input that carries no `aria-value*`: the number is its value text. A number that a person types or steps with the keyboard. Every story sits in
 * a `Field`, which gives it the accessible name.
 */
const meta = preview.meta({
	component: NumberInput,
	subcomponents: { NumberInputControl },
	parameters: {
		layout: "padded",
		controls: { include: ["step", "locale", "disabled", "readOnly"] },
	},
	args: {
		defaultValue: 5,
		step: 1,
		locale: "en-US",
		disabled: false,
		readOnly: false,
		onValueChange: fn(),
		onValueCommit: fn(),
	},
	argTypes: {
		step: { control: "inline-radio", options: [1, 5, 10] },
		locale: { control: "select", options: ["en-US", "de-DE", "fr-FR"] },
	},
	render: (args) => (
		<Field className="max-w-60">
			<FieldLabel>Daily draft limit</FieldLabel>
			<NumberInput {...args}>
				<NumberInputControl />
			</NumberInput>
		</Field>
	),
});

/** Use the arrow keys to step between 0 and 100. Home and End jump to the limits. */
export const Default = meta.story({
	args: { min: 0, max: 100 },
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Daily draft limit" });
		await expect(field).toHaveValue("5");
		await expect(field).toHaveAttribute("inputmode", "decimal");
		await expect(getComputedStyle(field).borderBottomColor).toBe(
			themeColor(field, "control-edge", "border-top-color"),
		);
		await userEvent.tab();
		await expect(field).toHaveFocus();
		await expectFocusRing(field);
		await userEvent.keyboard("{ArrowUp}");
		await expect(args.onValueChange).toHaveBeenCalledWith(
			6,
			expect.objectContaining({ reason: "step-key" }),
		);
	},
});

export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** The label names the field and a click on it moves focus there; the description is announced with it. */
export const InAField = meta.story({
	args: { min: 0, max: 1440 },
	render: (args) => (
		<Field className="max-w-60">
			<FieldLabel>Time between reviews (minutes)</FieldLabel>
			<NumberInput {...args}>
				<NumberInputControl />
			</NumberInput>
			<FieldDescription>From 0 to 1,440 minutes.</FieldDescription>
		</Field>
	),
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Time between reviews (minutes)" });
		await userEvent.click(canvas.getByText("Time between reviews (minutes)"));
		await expect(field).toHaveFocus();
		await expect(field).toHaveAccessibleDescription("From 0 to 1,440 minutes.");
	},
});

/** With bounds, arrow keys step by one, Page keys by ten, Home and End go to the bounds, and text that is not a number is not kept. */
export const Keyboard = meta.story({
	args: { defaultValue: 50, min: 0, max: 100 },
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Daily draft limit" });
		await userEvent.tab();
		await userEvent.keyboard("{ArrowUp}");
		await expect(field).toHaveValue("51");
		await userEvent.keyboard("{ArrowDown}{ArrowDown}");
		await expect(field).toHaveValue("49");
		await userEvent.keyboard("{PageUp}");
		await expect(field).toHaveValue("59");
		await userEvent.keyboard("{PageDown}");
		await expect(field).toHaveValue("49");
		await userEvent.keyboard("{Home}");
		await expect(field).toHaveValue("0");
		await userEvent.keyboard("{End}");
		await expect(field).toHaveValue("100");
		await userEvent.clear(field);
		await userEvent.keyboard("abc");
		await expect(field).toHaveValue("");
		await userEvent.keyboard("42{Enter}");
		await expect(field).toHaveValue("42");
	},
});

/** A typed value outside a form's range stays as typed, so the form can say why it is wrong; `min` and `max` are not passed. */
export const OutOfRangeIsKept = meta.story({
	args: { defaultValue: 2 },
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Daily draft limit" });
		await userEvent.clear(field);
		await userEvent.keyboard("2000{Enter}");
		await expect(field).toHaveValue("2,000");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(2000, expect.anything());
		await userEvent.clear(field);
		await userEvent.keyboard("-5{Enter}");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(-5, expect.anything());
	},
});

/** A decimal that the step does not hold is kept too: 25.004 is not rounded to 25. */
export const UnroundedIsKept = meta.story({
	argTypes: { step: { options: [0.01, 0.1, 1] } },
	args: { defaultValue: 1, step: 0.01 },
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Daily draft limit" });
		await userEvent.clear(field);
		await userEvent.keyboard("25.004{Enter}");
		await expect(field).toHaveValue("25.004");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(25.004, expect.anything());
		await userEvent.clear(field);
		await userEvent.keyboard("0.0049{Enter}");
		await expect(field).toHaveValue("0.0049");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(0.0049, expect.anything());
	},
});

/** The mouse wheel never changes the value, even while the field has focus. */
export const WheelDoesNotStep = meta.story({
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Daily draft limit" });
		await userEvent.click(field);
		field.dispatchEvent(new WheelEvent("wheel", { deltaY: -100, bubbles: true, cancelable: true }));
		await expect(field).toHaveValue("5");
	},
});

/** A disabled field takes no focus and no key. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Daily draft limit" });
		await expect(field).toBeDisabled();
		await userEvent.tab();
		await expect(field).not.toHaveFocus();
	},
});

/** An invalid field is marked, and its error is part of its description. */
export const Invalid = meta.story({
	args: { defaultValue: 1200 },
	render: (args) => (
		<Field className="max-w-60" invalid>
			<FieldLabel>Daily draft limit</FieldLabel>
			<NumberInput {...args}>
				<NumberInputControl />
			</NumberInput>
			<FieldError match>Enter a whole number from 0 to 1000.</FieldError>
		</Field>
	),
	play: async ({ canvas }) => {
		const field = canvas.getByRole("textbox", { name: "Daily draft limit" });
		await expect(field).toHaveAttribute("aria-invalid", "true");
		await expect(field).toHaveAccessibleDescription("Enter a whole number from 0 to 1000.");
		await expectInvalidFieldBorder(field);
	},
});

export const InvalidDark = meta.story({
	...Invalid.input,
	globals: { theme: "dark" },
});

function Controlled({ defaultValue, ...args }: React.ComponentProps<typeof NumberInput>) {
	const [value, setValue] = useState(defaultValue ?? null);
	return (
		<Field className="max-w-60">
			<FieldLabel>Monthly cap</FieldLabel>
			<NumberInput
				{...args}
				value={value}
				onValueChange={(next, details) => {
					args.onValueChange?.(next, details);
					setValue(next);
				}}
			>
				<NumberInputControl />
			</NumberInput>
		</Field>
	);
}

/** An amount keeps its decimals: the field shows the currency and `onValueChange` hands over the number. */
export const Currency = meta.story({
	args: { defaultValue: 19.99, min: 0, step: 0.01, format: { style: "currency", currency: "USD" } },
	argTypes: { step: { options: [0.01, 0.1, 1] } },
	render: (args) => <Controlled {...args} />,
	play: async ({ args, canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Monthly cap" });
		await expect(field).toHaveValue("$19.99");
		await expect(field).toHaveAttribute("inputmode", "decimal");
		await userEvent.clear(field);
		await userEvent.keyboard("25.5{Enter}");
		await expect(field).toHaveValue("$25.50");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(25.5, expect.anything());
	},
});

/** At 320 px the field fits the page without a horizontal scroll. */
export const Reflow = meta.story({
	...Default.input,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Daily draft limit" })).toBeVisible();
		await expectNoPageOverflow();
	},
});
