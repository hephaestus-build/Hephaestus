import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { TimeInput } from "@/components/ui/time-input";
import { paintedLayers } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";
import { expectGenuinelyDisabled, expectInvalidFieldBorder } from "@/test/controls";

/**
 * A group of spin buttons (APG), one for each part of the time. The value is a 24-hour string such as `14:30`, whichever clock the field shows.
 * The stories use `en-US`, a 12-hour clock with AM and PM, unless they show another one.
 */
const meta = preview.meta({
	component: TimeInput,
	parameters: { layout: "padded", controls: { include: ["locale", "disabled", "readOnly"] } },
	argTypes: { locale: { control: "select", options: ["en-US", "en-GB", "de-DE"] } },
	args: {
		defaultValue: "09:30",
		locale: "en-US",
		disabled: false,
		readOnly: false,
		onValueChange: fn(),
	},
	render: (args) => (
		<Field className="max-w-60">
			<FieldLabel>Send the summary at</FieldLabel>
			<TimeInput {...args} />
			<FieldDescription>Your local time.</FieldDescription>
		</Field>
	),
});

/** Change the locale to compare the 12-hour and 24-hour clocks. The stored time uses 24 hours. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "Send the summary at" });
		await expect(group).toHaveAccessibleDescription("Your local time.");
		const hour = canvas.getByRole("spinbutton", { name: "hour" });
		await userEvent.click(canvas.getByText("Send the summary at"));
		await expect(hour).toHaveFocus();
		await expect(getComputedStyle(hour).backgroundColor).toBe(themeColor(hour, "primary"));
		await expect(paintedLayers(getComputedStyle(group).boxShadow).length).toBeGreaterThan(0);
		await userEvent.keyboard("{ArrowUp}");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"10:30",
			expect.objectContaining({ reason: "step-key" }),
		);
	},
});

export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** Typing `230p` in an empty field gives half past two in the afternoon, and reports it once. */
export const TypeATime = meta.story({
	args: { defaultValue: null },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.tab();
		await userEvent.keyboard("230p");
		await expect(canvas.getByRole("spinbutton", { name: "AM/PM" })).toHaveValue("PM");
		await expect(args.onValueChange).toHaveBeenCalledTimes(1);
		await expect(args.onValueChange).toHaveBeenLastCalledWith("14:30", expect.anything());
	},
});

/** Arrow keys move between the parts and step them. Backspace empties a part, and the value is then `null`. */
export const Keyboard = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const minute = canvas.getByRole("spinbutton", { name: "minute" });
		const period = canvas.getByRole("spinbutton", { name: "AM/PM" });
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}");
		await expect(minute).toHaveFocus();
		await userEvent.keyboard("{Home}");
		await expect(minute).toHaveValue("00");
		await userEvent.keyboard("{ArrowRight}{ArrowDown}");
		await expect(period).toHaveValue("PM");
		await expect(args.onValueChange).toHaveBeenLastCalledWith("21:00", expect.anything());
		await userEvent.keyboard("{ArrowLeft}{Backspace}");
		await expect(minute).toHaveValue("");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(null, expect.anything());
	},
});

/** Pasting fills every part. */
export const Paste = meta.story({
	args: { hourCycle: 24 },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("spinbutton", { name: "hour" }));
		await userEvent.paste("18:45");
		await expect(canvas.getByRole("spinbutton", { name: "minute" })).toHaveValue("45");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"18:45",
			expect.objectContaining({ reason: "paste" }),
		);
	},
});

/** A 24-hour locale has no AM or PM. `granularity` adds the seconds. */
export const ClockWithSeconds = meta.story({
	args: {
		firstSegmentId: "first-time-part",
		locale: "de-DE",
		granularity: "second",
		defaultValue: "18:45:30",
	},
	play: async ({ canvas }) => {
		const parts = canvas.getAllByRole("spinbutton");
		await expect(parts[0]).toHaveAttribute("id", "first-time-part");
		await expect(parts).toHaveLength(3);
		await expect(parts[0]).toHaveValue("18");
		await expect(parts[2]).toHaveValue("30");
	},
});

/** A time after `max` stays as typed and is marked, so the form can explain the limit. */
export const OutOfRangeIsKept = meta.story({
	parameters: { controls: { include: ["disabled", "readOnly"] } },
	args: { min: "08:00", max: "18:00", defaultValue: "17:30", hourCycle: 24 },
	play: async ({ args, canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "Send the summary at" });
		await expect(group).not.toHaveAttribute("data-invalid");
		await userEvent.tab();
		await userEvent.keyboard("{ArrowUp}");
		await expect(args.onValueChange).toHaveBeenLastCalledWith("18:30", expect.anything());
		await expect(group).toHaveAttribute("data-invalid");
		await expectInvalidFieldBorder(group);
	},
});

/** The error of the field joins its description. */
export const Invalid = meta.story({
	render: (args) => (
		<Field className="max-w-60" invalid>
			<FieldLabel>Send the summary at</FieldLabel>
			<TimeInput {...args} />
			<FieldError match>Choose a time after the working day ends.</FieldError>
		</Field>
	),
	play: async ({ canvas }) => {
		const group = canvas.getByRole("group", { name: "Send the summary at" });
		await expect(group).toHaveAccessibleDescription("Choose a time after the working day ends.");
		await expectInvalidFieldBorder(group);
	},
});

export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas }) => {
		await expectGenuinelyDisabled(canvas.getByRole("spinbutton", { name: "hour" }));
	},
});

/** The parts take focus, so a person can read and copy them, and no key changes them. */
export const ReadOnly = meta.story({
	args: { readOnly: true },
	play: async ({ args, canvas, userEvent }) => {
		const hour = canvas.getByRole("spinbutton", { name: "hour" });
		await userEvent.tab();
		await expect(hour).toHaveFocus();
		await userEvent.keyboard("{ArrowUp}7");
		await expect(hour).toHaveValue("09");
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** On a right-to-left page the field starts on the right, and the hour still comes before the minute. */
export const RightToLeft = meta.story({
	render: (args) => (
		<div dir="rtl">
			<Field className="max-w-60">
				<FieldLabel>Send the summary at</FieldLabel>
				<TimeInput {...args} />
			</Field>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const hour = canvas.getByRole("spinbutton", { name: "hour" });
		const minute = canvas.getByRole("spinbutton", { name: "minute" });
		await expect(hour.getBoundingClientRect().right).toBeLessThan(
			minute.getBoundingClientRect().left + 1,
		);
		const field = canvas.getByRole("group").getBoundingClientRect();
		const last = canvas.getByRole("spinbutton", { name: "AM/PM" }).getBoundingClientRect();
		await expect(field.right - last.right).toBeLessThan(
			hour.getBoundingClientRect().left - field.left,
		);
		await userEvent.tab();
		await userEvent.keyboard("{ArrowRight}");
		await expect(minute).toHaveFocus();
	},
});

/** At 320 px the longest form, with seconds and AM or PM, fits the page. */
export const Reflow = meta.story({
	args: { granularity: "second", defaultValue: "18:45:30" },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		const group = canvas.getByRole("group", { name: "Send the summary at" });
		await expect(group.scrollWidth).toBeLessThanOrEqual(group.clientWidth);
		await expectNoPageOverflow();
	},
});
