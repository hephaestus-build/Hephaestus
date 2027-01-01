import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { Field, FieldLabel } from "@/components/ui/field";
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
	parameters: {
		layout: "padded",
	},
	args: {
		size: "default",
		disabled: false,
		readOnly: false,
		pending: false,
		muted: false,
		onCheckedChange: fn(),
	},
	argTypes: { size: { control: "inline-radio", options: ["sm", "default"] } },
	render: (args) => (
		<Field orientation="horizontal" className="w-fit">
			<FieldLabel>Show contributors</FieldLabel>
			<Switch {...args} />
		</Field>
	),
});

/** Click the label or press Space on the switch to change the setting. */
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
		await userEvent.click(canvas.getByText("Show contributors"));
		await expect(control).toBeChecked();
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
		await expect(control).toHaveAttribute("aria-busy", "true");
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

/** In a right-to-left row, the checked thumb moves left and stays inside its track. */
export const RightToLeft = meta.story({
	render: (args) => (
		<div dir="rtl">
			<Switch {...args} aria-label="Show contributors" />
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const control = canvas.getByRole("switch");
		const thumb = control.querySelector("[data-slot=switch-thumb]");
		if (!thumb) {
			throw new Error("Missing switch thumb");
		}
		const track = control.getBoundingClientRect();
		await userEvent.click(control);
		await expect(control).toBeChecked();
		await waitFor(async () => {
			const position = thumb.getBoundingClientRect();
			await expect(position.left).toBeGreaterThanOrEqual(track.left);
			await expect(position.left).toBeLessThan(track.left + track.width / 2);
		});
	},
});

/** A disabled switch shows the stored preference even when it cannot change. */
export const Disabled = meta.story({
	args: { disabled: true, defaultChecked: true },
	play: async ({ canvas, userEvent, args }) => {
		const control = canvas.getByRole("switch", { checked: true });
		await expect(control).toHaveAttribute("data-disabled");
		await userEvent.tab();
		await expect(control).not.toHaveFocus();
		await expect(args.onCheckedChange).not.toHaveBeenCalled();
	},
});

/** The value shows without the active colour, and the switch still changes it. */
export const Muted = meta.story({
	args: { muted: true, defaultChecked: true },
	play: async ({ args, canvas, userEvent }) => {
		const control = canvas.getByRole("switch", { checked: true });
		await expect(getComputedStyle(control).backgroundColor).toBe(
			themeColor(control, "muted-foreground"),
		);
		await userEvent.click(control);
		await expect(control).not.toBeChecked();
		await expect(getComputedStyle(control).backgroundColor).toBe(
			themeColor(control, "control-edge"),
		);
		await expect(args.onCheckedChange).toHaveBeenCalledOnce();
	},
});

export const MutedDarkMode = meta.story({
	...Muted.input,
	globals: { theme: "dark" },
});
