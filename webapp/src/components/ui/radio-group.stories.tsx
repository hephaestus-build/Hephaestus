import { checkPattern } from "@ui-sdk/core/testing";
import { useId, type ComponentProps } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Label } from "@/components/ui/label";
import { RadioGroup, RadioGroupCard, RadioGroupItem } from "@/components/ui/radio-group";
import { expectFocusRing } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";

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
	subcomponents: { RadioGroupCard, RadioGroupItem },
	parameters: {
		layout: "padded",
	},
	args: {
		"aria-label": "Review scope",
		disabled: false,
		readOnly: false,
		required: false,
		loop: true,
		onValueChange: fn(),
	},
	render: (args) => (
		<RadioGroup {...args}>
			<Choice value="changed" label="Changed files" />
			<Choice value="all" label="All files" />
		</RadioGroup>
	),
});

/** Tab enters the group. Arrow keys select the next option and wrap when `loop` is on. */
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
		const radio = canvas.getByRole("radio", { name: "Changed files" });
		await expect(radio).toHaveAttribute("data-unchecked");
		await expect(getComputedStyle(radio).borderTopColor).toBe(
			themeColor(radio, "control-edge", "border-top-color"),
		);
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(radio).toBeChecked();
		await expect(radio).toHaveAttribute("data-checked");
		await expectFocusRing(radio);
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

function Card({
	title,
	text,
	...props
}: ComponentProps<typeof RadioGroupCard> & { title: string; text: string }) {
	return (
		<RadioGroupCard {...props}>
			<span className="pe-7 font-semibold">{title}</span>
			<span className="text-muted-foreground">{text}</span>
		</RadioGroupCard>
	);
}

/** A card is one radio: arrow keys move and select, and the checked state follows. */
export const CardKeyboard = meta.story({
	args: { "aria-label": "Workspace size", defaultValue: "small" },
	render: (args) => (
		<RadioGroup {...args} className="md:grid-cols-3">
			<Card value="small" title="Small" text="Fits one team." />
			<Card value="medium" title="Medium" text="Fits one department." />
			<Card value="large" title="Large" text="Fits the whole company." />
		</RadioGroup>
	),
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("radio", { name: /^Small/u })).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		const medium = canvas.getByRole("radio", { name: /^Medium/u });
		await expect(medium).toHaveFocus();
		await expect(medium).toHaveAttribute("aria-checked", "true");
		await expect(canvas.getByRole("radio", { name: /^Small/u })).toHaveAttribute(
			"aria-checked",
			"false",
		);
		await expect(args.onValueChange).toHaveBeenCalledWith(
			"medium",
			expect.objectContaining({ reason: "list-navigation" }),
		);
	},
});

/** A disabled card keeps its answer and is skipped by the arrow keys. */
export const CardDisabled = meta.story({
	args: { "aria-label": "Workspace size", defaultValue: "small" },
	render: (args) => (
		<RadioGroup {...args} className="md:grid-cols-3">
			<Card value="small" title="Small" text="Fits one team." />
			<Card value="medium" disabled title="Medium" text="Fits one department." />
			<Card value="large" title="Large" text="Fits the whole company." />
		</RadioGroup>
	),
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("radio", { name: /^Medium/u })).toHaveAttribute("data-disabled");
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}");
		await expect(canvas.getByRole("radio", { name: /^Large/u })).toHaveAttribute(
			"aria-checked",
			"true",
		);
	},
});

/** An invalid group marks the group, not each card. */
export const CardInvalid = meta.story({
	args: { "aria-label": "Workspace size", "aria-invalid": true, required: true },
	render: (args) => (
		<RadioGroup {...args} className="md:grid-cols-3">
			<Card value="small" title="Small" text="Fits one team." />
			<Card value="large" title="Large" text="Fits the whole company." />
		</RadioGroup>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("radiogroup", { name: "Workspace size" })).toBeInvalid();
		await expect(canvas.queryByRole("radio", { checked: true })).toBeNull();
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
export const DarkMode = meta.story({
	...NoSelection.input,
	globals: { theme: "dark" },
});
