import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";

const meta = preview.meta({
	component: SegmentedControl,
	subcomponents: { SegmentedControlItem },
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { "aria-label": "Time range", defaultValue: "30", onValueChange: fn() },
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

/** Nothing chosen, as when the page shows a custom range: no radio is checked and no indicator shows. */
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

export const DarkMode = meta.story({ globals: { theme: "dark" } });
