import { type ComponentProps, useId } from "react";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { Checkbox } from "@/components/ui/checkbox";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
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

/** The label names a control that a native label cannot reach, such as a radio group. */
export const NamesGroup = meta.story({
	args: { children: "Review scope" },
	render: (args) => (
		<div className="grid gap-2">
			<Label {...args} htmlFor="label-scope" />
			<RadioGroup id="label-scope" defaultValue="all">
				<RadioGroupItem value="changed" aria-label="Changed files" />
				<RadioGroupItem value="all" aria-label="All files" />
			</RadioGroup>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("radiogroup", { name: "Review scope" });
		await expect(group).toBeVisible();
		await userEvent.click(canvas.getByText("Review scope"));
		await expect(canvas.getByRole("radio", { name: "All files" })).toHaveFocus();
	},
});

/** A label that wraps its control names it, and pressing the label toggles it. */
export const WrapsControl = meta.story({
	args: { children: undefined },
	render: () => (
		// oxlint-disable-next-line jsx-a11y/label-has-associated-control -- The rule does not see the Checkbox wrapper as a control.
		<Label>
			<Checkbox />
			Accept the terms
		</Label>
	),
	play: async ({ canvas, userEvent }) => {
		const box = canvas.getByRole("checkbox", { name: "Accept the terms" });
		await expect(box).not.toBeChecked();
		await userEvent.click(canvas.getByText("Accept the terms"));
		await expect(box).toBeChecked();
	},
});

/** A focusable control that carries only `aria-disabled` dims the label beside it. */
export const AriaDisabledPeer = meta.story({
	args: { children: "Workspace name" },
	render: (args) => (
		<div className="grid gap-2">
			<input
				id="label-aria-disabled"
				aria-disabled="true"
				className="peer order-2 rounded-md border px-3 py-1"
			/>
			<Label {...args} htmlFor="label-aria-disabled" className="order-1" />
		</div>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("textbox", { name: "Workspace name" })).toBeVisible();
		await expect(canvas.getByText("Workspace name")).toHaveClass("peer-aria-disabled:opacity-50");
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
export const DarkMode = meta.story({
	...Default.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});
