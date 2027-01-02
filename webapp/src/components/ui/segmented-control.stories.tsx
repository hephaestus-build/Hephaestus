import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";

const meta = preview.meta({
	component: SegmentedControl,
	subcomponents: { SegmentedControlItem },
	parameters: {
		layout: "padded",
	},
	argTypes: { orientation: { control: "inline-radio", options: ["horizontal", "vertical"] } },
	args: {
		orientation: "horizontal",
		loop: true,
		readOnly: false,
		disabled: false,
		"aria-label": "Time range",
		defaultValue: "30",
		onValueChange: fn(),
	},
	render: (args) => (
		<SegmentedControl {...args}>
			<SegmentedControlItem value="7">7 days</SegmentedControlItem>
			<SegmentedControlItem value="30">30 days</SegmentedControlItem>
			<SegmentedControlItem value="90">90 days</SegmentedControlItem>
			<SegmentedControlItem value="all">All time</SegmentedControlItem>
		</SegmentedControl>
	),
});

/** A radio group: one tab stop, arrows move and check, and the indicator sits behind the choice. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const group = canvas.getByRole("radiogroup", { name: "Time range" });
		await checkPattern(group, "radio-group");
		await userEvent.click(canvas.getByRole("radio", { name: "90 days" }));
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"90",
			expect.objectContaining({ reason: "item-press" }),
		);
		const indicator = group.querySelector('[data-slot="segmented-control-indicator"]');
		const chosen = canvas.getByRole("radio", { name: "90 days" });
		await waitFor(async () =>
			expect(indicator?.getBoundingClientRect().left).toBeCloseTo(
				chosen.getBoundingClientRect().left,
				0,
			),
		);
		await expect(indicator?.getBoundingClientRect().width).toBeCloseTo(
			chosen.getBoundingClientRect().width,
			0,
		);
	},
});

/** Nothing chosen, as when the page shows a custom period: no radio is checked and no indicator shows. */
export const NoneChosen = meta.story({
	args: { defaultValue: null },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("radio", { checked: true })).toBeNull();
		await expect(
			canvas.getByRole("radiogroup").querySelector('[data-slot="segmented-control-indicator"]'),
		).not.toBeVisible();
	},
});

export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas }) => {
		for (const radio of canvas.getAllByRole("radio")) {
			await expect(radio).toHaveAttribute("aria-disabled", "true");
		}
	},
});

export const DarkMode = meta.story({
	globals: { theme: "dark" },
});

/** The indicator follows a selection down the column, including after a keyboard change. */
export const Vertical = meta.story({
	args: { orientation: "vertical" },
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("radiogroup");
		const current = canvas.getByRole("radio", { name: "30 days" });
		const next = canvas.getByRole("radio", { name: "90 days" });
		await expect(next.getBoundingClientRect().top).toBeGreaterThanOrEqual(
			current.getBoundingClientRect().bottom,
		);
		await userEvent.tab();
		await userEvent.keyboard("{ArrowDown}");
		await expect(next).toHaveFocus();
		await expect(next).toBeChecked();
		const indicator = group.querySelector('[data-slot="segmented-control-indicator"]');
		await waitFor(async () =>
			expect(indicator?.getBoundingClientRect().top).toBeCloseTo(
				next.getBoundingClientRect().top,
				0,
			),
		);
	},
});
