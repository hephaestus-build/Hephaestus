import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { DateRangeFacet } from "./DateRangeFacet";

const meta = preview.meta({
	component: DateRangeFacet,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { title: "Recorded", value: undefined, onChange: fn() },
});

/**
 * The trigger is named after the date it filters, not after dates in general: several screens send
 * different timestamps through this control, and "Date" on all of them tells an operator nothing.
 */
export const Empty = meta.story({
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("button", { name: "Recorded" })).toBeVisible();
	},
});

export const StartOnly = meta.story({
	args: { value: { from: new Date(2026, 6, 1) } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("From 1 Jul 2026")).toBeVisible();
		canvas.getByRole("button", { name: "Recorded: From 1 Jul 2026" });
	},
});

export const FullRange = meta.story({
	args: { title: "Composed", value: { from: new Date(2026, 6, 1), to: new Date(2026, 6, 24) } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("1 Jul – 24 Jul 2026")).toBeVisible();
		canvas.getByRole("button", { name: "Composed: 1 Jul – 24 Jul 2026" });
	},
});

export const OpenedCalendar = meta.story({
	play: async ({ canvas }) => {
		const trigger = await canvas.findByRole("button", { name: "Recorded" });

		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(trigger);
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
	},
});

/**
 * Without "Clear selection" a range can be replaced by picking another but never removed, leaving an
 * operator who narrowed to one week no way back short of the toolbar's blanket Reset.
 */
export const ClearAPickedRange = meta.story({
	args: { value: { from: new Date(2026, 6, 1), to: new Date(2026, 6, 24) } },
	play: async ({ args, canvas }) => {
		await userEvent.click(await canvas.findByRole("button", { name: /^Recorded:/u }));
		await userEvent.click(await screen.findByRole("button", { name: "Clear selection" }));
		await expect(args.onChange).toHaveBeenCalledWith(undefined);
	},
});

export const NothingToClear = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		await userEvent.click(await canvas.findByRole("button", { name: "Recorded" }));
		await screen.findByRole("grid");
		await expect(screen.queryByRole("button", { name: "Clear selection" })).not.toBeInTheDocument();
	},
});

/**
 * Every date this control filters already happened, so the calendar ends today: the next month is
 * out of reach and no later day can be picked.
 */
export const EndsToday = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas }) => {
		await userEvent.click(await canvas.findByRole("button", { name: "Recorded" }));
		await screen.findByRole("grid");
		await expect(screen.getByRole("button", { name: /next month/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
