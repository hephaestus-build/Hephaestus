import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";

const meta = preview.meta({
	component: Field,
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
