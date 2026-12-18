import { checkPattern } from "@ui-sdk/core/testing";
import { useId, type ComponentProps } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Label } from "@/components/ui/label";
import { RadioGroup, RadioGroupItem } from "@/components/ui/radio-group";
import { expectNoPageOverflow } from "@/stories/reflow";

function Choice({ label, ...props }: ComponentProps<typeof RadioGroupItem> & { label: string }) {
	const id = useId();
	return (
		<div className="flex items-center gap-2">
			<RadioGroupItem {...props} id={id} />
			<Label htmlFor={id}>{label}</Label>
		</div>
	);
}

const meta = preview.meta({
	component: RadioGroup,
	subcomponents: { RadioGroupItem },
	tags: ["autodocs"],
	args: { "aria-label": "Review scope", onValueChange: fn() },
	render: (args) => (
		<RadioGroup {...args}>
			<Choice value="changed" label="Changed files" />
			<Choice value="all" label="All files" />
		</RadioGroup>
	),
});

/** The named group has one tab stop and follows the radio group pattern. */
export const Default = meta.story({
	args: { defaultValue: "changed" },
	play: async ({ canvas }) => {
		await checkPattern(canvas.getByRole("radiogroup", { name: "Review scope" }), "radio-group");
	},
});

/** With no initial choice, Space selects the focused option. */
export const NoSelection = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await expect(canvas.queryByRole("radio", { checked: true })).toBeNull();
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(canvas.getByRole("radio", { name: "Changed files", checked: true })).toHaveFocus();
		await expect(args.onValueChange).toHaveBeenCalledWith(
			"changed",
			expect.objectContaining({ reason: "item-press" }),
		);
	},
});

/** Arrow keys skip an unavailable option and wrap to the first. */
export const DisabledOption = meta.story({
	args: { defaultValue: "changed" },
	render: (args) => (
		<RadioGroup {...args}>
			<Choice value="changed" label="Changed files" />
			<Choice value="staged" disabled label="Staged files" />
			<Choice value="all" label="All files" />
		</RadioGroup>
	),
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.tab();
		await userEvent.keyboard("{ArrowDown}");
		await expect(canvas.getByRole("radio", { name: "All files", checked: true })).toHaveFocus();
		await expect(args.onValueChange).toHaveBeenCalledWith(
			"all",
			expect.objectContaining({ reason: "list-navigation" }),
		);
		await userEvent.keyboard("{ArrowDown}");
		await expect(canvas.getByRole("radio", { name: "Changed files", checked: true })).toHaveFocus();
	},
});

/** Disabling the group disables both options. */
export const Disabled = meta.story({
	args: { disabled: true, defaultValue: "changed" },
	play: async ({ canvas }) => {
		for (const choice of canvas.getAllByRole("radio")) {
			await expect(choice).toHaveAttribute("data-disabled");
		}
	},
});

/** Read-only choices keep their selection when the reader presses another label. */
export const ReadOnly = meta.story({
	args: { readOnly: true, defaultValue: "changed" },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByText("All files"));
		await expect(canvas.getByRole("radio", { name: "Changed files" })).toBeChecked();
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** A required group can explain why a choice is missing. */
export const Invalid = meta.story({
	args: { "aria-invalid": true, required: true, "aria-describedby": "scope-error" },
	render: (args) => (
		<div>
			<RadioGroup {...args}>
				<Choice value="changed" label="Changed files" />
				<Choice value="all" label="All files" />
			</RadioGroup>
			<p id="scope-error" className="text-sm text-destructive">
				Choose which files to review.
			</p>
		</div>
	),
	play: async ({ canvas }) => {
		const group = canvas.getByRole("radiogroup", { name: "Review scope" });
		await expect(group).toBeInvalid();
		await expect(group).toHaveAccessibleDescription("Choose which files to review.");
	},
});

/** A multi-line option stays next to its radio at 320 px. */
export const LongLabel = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<RadioGroup {...args}>
			<Choice
				value="changed"
				label="Only files that changed since the last time you reviewed this pull request"
			/>
			<Choice value="all" label="All files" />
		</RadioGroup>
	),
	play: async () => expectNoPageOverflow(),
});

/** The selected option remains distinct in dark mode. */
export const DarkMode = meta.story({ globals: { theme: "dark" }, args: { defaultValue: "all" } });
