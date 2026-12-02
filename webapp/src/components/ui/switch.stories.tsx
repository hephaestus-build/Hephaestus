import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Switch } from "@/components/ui/switch";
import { expectFocusRing } from "@/stories/focus";
import { themeColor } from "@/stories/theme-color";

/** The spinner is decoration, hidden from assistive technology, so no query by role finds it. */
const SPINNER = '[data-slot="spinner"]';

/**
 * `pending` marks a switch whose change is in flight: it turns read-only at once and keeps its
 * focus, and its spinner shows in the thumb only after a second.
 */
const meta = preview.meta({
	component: Switch,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { "aria-label": "Show contributors", onCheckedChange: fn() },
});

export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Show contributors", checked: false });
		await expect(control).toHaveAttribute("data-unchecked");
		await expect(getComputedStyle(control).backgroundColor).toBe(
			themeColor(control, "control-edge"),
		);
		await userEvent.tab();
		await userEvent.keyboard(" ");
		await expect(control).toHaveAttribute("data-checked");
		await expect(control).toBeChecked();
		await expect(getComputedStyle(control).backgroundColor).toBe(themeColor(control, "primary"));
		await expectFocusRing(control);
		await userEvent.keyboard(" ");
		await expect(control).toHaveAttribute("data-unchecked");
		await expect(args.onCheckedChange).toHaveBeenCalledTimes(2);
		await userEvent.tab();
	},
});

export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** A change that has taken longer than a second: the spinner shows inside the switch, which stays put. */
export const Pending = meta.story({
	args: { pending: true, defaultChecked: true },
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { name: "Show contributors" });
		const before = control.getBoundingClientRect().left;
		await waitFor(async () => expect(control.querySelector(SPINNER)).toBeVisible(), {
			timeout: 3000,
		});
		await expect(control.getBoundingClientRect().left).toBe(before);
		await userEvent.click(control);
		await expect(args.onCheckedChange).not.toHaveBeenCalled();
		await expect(control).toBeChecked();
	},
});
