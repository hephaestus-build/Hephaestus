import { type ComponentProps, useId } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { expectNoPageOverflow } from "@/stories/reflow";

function NamedField({
	disabled = false,
	...props
}: ComponentProps<typeof Label> & { disabled?: boolean }) {
	const id = useId();
	return (
		<div className="grid gap-2">
			<Label {...props} htmlFor={id} />
			<Input id={id} disabled={disabled} />
		</div>
	);
}

const meta = preview.meta({
	component: Label,
	tags: ["autodocs"],
	args: { children: "Workspace name" },
	render: (args) => <NamedField {...args} />,
});

/** Pressing the label focuses its field. The label itself adds no tab stop. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		const field = canvas.getByRole("textbox", { name: "Workspace name" });
		await userEvent.tab();
		await expect(field).toHaveFocus();
		await userEvent.tab();
		await userEvent.click(canvas.getByText("Workspace name"));
		await expect(field).toHaveFocus();
	},
});

/** A disabled control still has a visible name. */
export const Disabled = meta.story({
	render: (args) => <NamedField {...args} disabled />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByText("Workspace name"));
		const field = canvas.getByRole("textbox", { name: "Workspace name" });
		await expect(field).toBeDisabled();
		await expect(field).not.toHaveFocus();
	},
});

/** A long label supplies the complete accessible name at 320 px. */
export const LongLabel = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { children: "Name that members will see when they open this workspace from an invitation" },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("textbox", {
				name: "Name that members will see when they open this workspace from an invitation",
			}),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** The label and its field use the dark theme. */
export const DarkMode = meta.story({ ...Default.input, globals: { theme: "dark" } });
