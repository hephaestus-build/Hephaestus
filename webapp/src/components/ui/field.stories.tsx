import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	Field,
	FieldContent,
	FieldDescription,
	FieldError,
	FieldGroup,
	FieldLabel,
	FieldLegend,
	FieldSeparator,
	FieldSet,
	FieldTitle,
} from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { Switch } from "@/components/ui/switch";

const color = (element: HTMLElement) => getComputedStyle(element).color;

const meta = preview.meta({
	component: Field,
	subcomponents: {
		FieldContent,
		FieldDescription,
		FieldError,
		FieldGroup,
		FieldLabel,
		FieldLegend,
		FieldSeparator,
		FieldSet,
		FieldTitle,
	},
	tags: ["autodocs"],
	parameters: { layout: "centered" },
	render: (args) => (
		<Field {...args}>
			<FieldLabel>Display name</FieldLabel>
			<Input defaultValue="Octavia" />
			{args.children}
		</Field>
	),
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Display name" });
		await userEvent.click(canvas.getByText("Display name"));
		await expect(field).toHaveFocus();
	},
});

export const WithHint = meta.story({
	args: { children: <FieldDescription>This name appears on your profile.</FieldDescription> },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Display name" })).toHaveAccessibleDescription(
			"This name appears on your profile.",
		);
	},
});

export const WithError = meta.story({
	args: {
		invalid: true,
		children: (
			<>
				<FieldDescription>This name appears on your profile.</FieldDescription>
				<FieldError match>This name is already in use.</FieldError>
			</>
		),
	},
	play: async ({ canvas }) => {
		const field = canvas.getByRole("textbox", { name: "Display name" });
		await expect(field).toHaveAttribute("aria-invalid", "true");
		await expect(field).toHaveAccessibleDescription(
			"This name appears on your profile. This name is already in use.",
		);
	},
});

/**
 * With `invalidTint="error"` an invalid field colors only its error, and leaves the label, the
 * description and the control's content alone, as a field around choice cards needs.
 */
export const InvalidErrorOnly = meta.story({
	args: {
		invalid: true,
		invalidTint: "error",
		children: (
			<>
				<FieldDescription>This name appears on your profile.</FieldDescription>
				<FieldError match>This name is already in use.</FieldError>
			</>
		),
	},
	play: async ({ canvas }) => {
		const input = canvas.getByRole("textbox", { name: "Display name" });
		await expect(input).toHaveAttribute("aria-invalid", "true");
		const error = canvas.getByText("This name is already in use.");
		await expect(color(canvas.getByText("This name appears on your profile."))).not.toBe(
			color(error),
		);
		await expect(color(canvas.getByText("Display name"))).not.toBe(color(error));
	},
});

export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Display name" })).toBeDisabled();
	},
});

export const Required = meta.story({
	render: (args) => (
		<form className="space-y-4" onSubmit={(event) => event.preventDefault()}>
			<Field {...args}>
				<FieldLabel>Display name</FieldLabel>
				<Input required />
				<FieldError match="valueMissing">Enter a display name.</FieldError>
			</Field>
			<Button type="submit">Save</Button>
		</form>
	),
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Display name" });
		await expect(field).toBeRequired();
		await userEvent.click(canvas.getByRole("button", { name: "Save" }));
		await expect(field).toHaveFocus();
		await expect(field).toHaveAccessibleDescription("Enter a display name.");
		await userEvent.type(field, "Octavia");
		await expect(field).toBeValid();
		await expect(field).not.toHaveAccessibleDescription();
	},
});

const width = (element: Element) => element.getBoundingClientRect().width;

/** The element that a pointer at the centre of `element` would press: `userEvent` does not hit-test. */
const hitAt = (element: Element) => {
	const box = element.getBoundingClientRect();
	return document.elementFromPoint(box.x + box.width / 2, box.y + box.height / 2);
};

const MODELS = [
	{ value: "small", label: "Small model" },
	{ value: "large", label: "Large model" },
];

/**
 * An open select is a child of its field while it shows. It keeps its trigger's width, so neither the
 * open list nor the closing one covers the switch beside it. A chosen model, as on the AI models page,
 * opens the list over the trigger's row: an empty select opens it below, where it covers nothing.
 */
export const SelectBesideSwitch = meta.story({
	parameters: { layout: "padded" },
	render: () => (
		<div className="flex items-end gap-6">
			<Field className="w-64">
				<FieldLabel>Model</FieldLabel>
				<Select items={MODELS} defaultValue="small">
					<SelectTrigger aria-label="Model" className="w-full">
						<SelectValue placeholder="Select a model…" />
					</SelectTrigger>
					<SelectContent aria-label="Model">
						<SelectItem value="small">Small model</SelectItem>
						<SelectItem value="large">Large model</SelectItem>
					</SelectContent>
				</Select>
			</Field>
			<Field orientation="horizontal" className="w-auto">
				<FieldLabel>Use this model</FieldLabel>
				<Switch />
			</Field>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("combobox", { name: "Model" });
		await userEvent.click(trigger);
		const list = await screen.findByRole("listbox", { name: "Model" });
		const toggle = canvas.getByRole("switch", { name: "Use this model" });
		await expect(Math.abs(width(list) - width(trigger))).toBeLessThanOrEqual(1);
		await expect(toggle.contains(hitAt(toggle))).toBe(true);
		await userEvent.click(await screen.findByRole("option", { name: "Large model" }));
		await expect(toggle.contains(hitAt(toggle))).toBe(true);
		await userEvent.click(toggle);
		await expect(toggle).toBeChecked();
		await expect(trigger).toHaveTextContent("Large model");
	},
});

export const DarkMode = meta.story({
	...WithError.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});
