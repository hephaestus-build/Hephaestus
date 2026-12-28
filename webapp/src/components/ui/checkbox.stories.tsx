import { checkPattern } from "@ui-sdk/core/testing";
import { useId, type ComponentProps } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Checkbox } from "@/components/ui/checkbox";
import { Label } from "@/components/ui/label";
import { expectFocusRing } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";

function Choice({ label, ...props }: ComponentProps<typeof Checkbox> & { label: string }) {
	const id = useId();
	return (
		<div className="flex items-center gap-2">
			<Checkbox {...props} id={id} />
			<Label htmlFor={id}>{label}</Label>
		</div>
	);
}

const meta = preview.meta({
	component: Checkbox,
	parameters: { layout: "padded" },
	args: { disabled: false, readOnly: false, required: false, onCheckedChange: fn() },
	render: (args) => <Choice {...args} label="Include archived repositories" />,
});

/** The visible label names the control and Space toggles it. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const box = canvas.getByRole("checkbox", { name: "Include archived repositories" });
		await expect(getComputedStyle(box).borderTopColor).toBe(
			themeColor(box, "control-edge", "border-top-color"),
		);
		await checkPattern(box, "checkbox");
	},
});

/** Space clears a checked box. Pressing the label checks it again. */
export const Checked = meta.story({
	args: { defaultChecked: true },
	play: async ({ args, canvas, userEvent }) => {
		const box = canvas.getByRole("checkbox", {
			name: "Include archived repositories",
			checked: true,
		});
		await userEvent.tab();
		await expectFocusRing(box);
		await expect(getComputedStyle(box).backgroundColor).toBe(themeColor(box, "primary"));
		await userEvent.keyboard(" ");
		await expect(box).not.toBeChecked();
		await expect(box).toHaveAttribute("data-unchecked");
		await expect(args.onCheckedChange).toHaveBeenCalledWith(
			false,
			expect.objectContaining({ reason: "press" }),
		);
		await userEvent.click(canvas.getByText("Include archived repositories"));
		await expect(box).toBeChecked();
		await expect(box).toHaveAttribute("data-checked");
	},
});

/** A disabled box ignores a press on its label. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ args, canvas, userEvent }) => {
		const box = canvas.getByRole("checkbox", { name: "Include archived repositories" });
		await expect(box).toHaveAttribute("data-disabled");
		await userEvent.click(canvas.getByText("Include archived repositories"));
		await expect(args.onCheckedChange).not.toHaveBeenCalled();
	},
});

/** A read-only box takes focus without changing its value. */
export const ReadOnly = meta.story({
	args: { readOnly: true, defaultChecked: true },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(
			canvas.getByRole("checkbox", { name: "Include archived repositories", checked: true }),
		).toHaveFocus();
		await expect(args.onCheckedChange).not.toHaveBeenCalled();
	},
});

/** A missing confirmation has an explanation that a screen reader can announce. */
export const Invalid = meta.story({
	args: { required: true, "aria-invalid": true },
	render: (args) => (
		<div>
			<Choice
				{...args}
				aria-describedby="confirm-access-error"
				label="I checked who will have access"
			/>
			<p id="confirm-access-error" className="text-sm text-destructive">
				Check the member list before you continue.
			</p>
		</div>
	),
	play: async ({ canvas }) => {
		const box = canvas.getByRole("checkbox", { name: "I checked who will have access" });
		await expect(box).toBeInvalid();
		await expect(box).toHaveAccessibleDescription("Check the member list before you continue.");
	},
});

/** A long label wraps beside the checkbox. */
export const LongLabel = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Choice
			{...args}
			label="Include archived repositories when I search for work that still needs a review"
		/>
	),
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("checkbox", { name: /Include archived repositories when/u }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** A selected box retains its check mark on a dark surface. */
export const DarkMode = meta.story({
	...Checked.input,
	globals: { theme: "dark" },
});
