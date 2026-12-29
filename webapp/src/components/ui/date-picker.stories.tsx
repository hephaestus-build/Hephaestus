import { type ComponentProps, useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { CalendarMonth, CalendarNavigation } from "@/components/ui/calendar";
import {
	DatePicker,
	DatePickerClear,
	DatePickerContent,
	DatePickerField,
	DatePickerHint,
	DatePickerInput,
	DatePickerPreset,
	DatePickerTrigger,
	type DatePickerValue,
} from "@/components/ui/date-picker";
import {
	Field,
	FieldDescription,
	FieldError,
	FieldLabel,
	FieldLegend,
	FieldSet,
} from "@/components/ui/field";
import { paintedLayers } from "@/stories/focus";
import { expectDismissed, expectSettledVisible } from "@/stories/overlay";
import { expectNoPageOverflow, expectTargetSize, expectWithinViewport } from "@/stories/reflow";
import { expectGenuinelyDisabled, expectInvalidFieldBorder } from "@/test/controls";

function DueDate(args: ComponentProps<typeof DatePicker>) {
	return (
		<DatePicker {...args}>
			<DatePickerField>
				<DatePickerInput />
				<DatePickerClear />
				<DatePickerTrigger />
			</DatePickerField>
			<DatePickerHint />
			<DatePickerContent />
		</DatePicker>
	);
}

function RangeField() {
	return (
		<DatePickerField>
			<DatePickerInput aria-label="First day" />
			<span aria-hidden className="text-muted-foreground">
				–
			</span>
			<DatePickerInput end aria-label="Last day" />
			<DatePickerClear aria-label="Clear dates" />
			<DatePickerTrigger />
		</DatePickerField>
	);
}

/** The frame draws the edge and the error for the input inside it. */
function fieldOf(input: HTMLElement): HTMLElement {
	const field = input.closest<HTMLElement>("[data-slot='date-picker-field']");
	if (field === null) {
		throw new Error("The input is not inside a DatePickerField.");
	}
	return field;
}

/**
 * A text field with a calendar dialog (APG). A person can type the date or pick it, and `onValueChange` gives the same ISO string for both.
 * Every story fixes `today` to Wednesday 15 July 2026.
 */
const meta = preview.meta({
	component: DatePicker,
	subcomponents: {
		DatePickerField,
		DatePickerInput,
		DatePickerTrigger,
		DatePickerClear,
		DatePickerHint,
		DatePickerContent,
		DatePickerPreset,
	},
	parameters: {
		layout: "padded",
		controls: { include: ["locale", "presentation", "closeOnSelect", "disabled", "readOnly"] },
	},
	argTypes: {
		locale: { control: "select", options: ["en-GB", "en-US", "de-DE", "fr-FR"] },
		presentation: { control: "inline-radio", options: ["popover", "sheet", "auto"] },
	},
	args: {
		defaultValue: "2026-07-16",
		locale: "en-GB",
		presentation: "popover",
		closeOnSelect: true,
		disabled: false,
		readOnly: false,
		today: "2026-07-15",
		onValueChange: fn(),
		onOpenChange: fn(),
	},
	render: (args) => (
		<Field className="max-w-60">
			<FieldLabel>Due date</FieldLabel>
			<DueDate {...args} />
		</Field>
	),
});

/** Type a date in the format below the field, or press Alt+Down to pick one from the calendar. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const input = canvas.getByRole("textbox", { name: "Due date" });
		await expect(input).toHaveValue("16/07/2026");
		await expect(input).toHaveAccessibleDescription("DD/MM/YYYY");
		await userEvent.tab();
		await expect(input).toHaveFocus();
		await expect(paintedLayers(getComputedStyle(fieldOf(input)).boxShadow).length).toBeGreaterThan(
			0,
		);

		await userEvent.keyboard("{Alt>}{ArrowDown}{/Alt}");
		const dialog = await screen.findByRole("dialog", { name: "Choose date" });
		await expectSettledVisible(dialog);
		await waitFor(async () =>
			expect(within(dialog).getByRole("gridcell", { name: /\b16 July 2026/u })).toHaveFocus(),
		);
		await userEvent.keyboard("{ArrowRight}{Enter}");
		await expectDismissed();
		await expect(input).toHaveValue("17/07/2026");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"2026-07-17",
			expect.objectContaining({ reason: "item-press" }),
		);
		await waitFor(async () => expect(input).toHaveFocus());
	},
});

export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** The calendar opens from the button below the whole field. Escape closes it and leaves the value alone. */
export const Open = meta.story({
	render: (args) => (
		<Field className="mx-4 max-w-60">
			<FieldLabel>Due date</FieldLabel>
			<DueDate {...args} />
		</Field>
	),
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: /^Choose date/u });
		const input = canvas.getByRole("textbox", { name: "Due date" });
		await expectTargetSize(trigger);
		await userEvent.click(trigger);
		const dialog = await screen.findByRole("dialog", { name: "Choose date" });
		await expectSettledVisible(dialog);
		const field = fieldOf(input).getBoundingClientRect();
		const popup = dialog.getBoundingClientRect();
		await expect(popup.top).toBeGreaterThan(field.bottom);
		await expect(Math.abs(popup.left - field.left)).toBeLessThanOrEqual(1);
		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(
			false,
			expect.objectContaining({ reason: "escape-key" }),
		);
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** A short date, digits alone and the ISO form all read as the same day once Enter commits them. */
export const Typing = meta.story({
	args: { defaultValue: null },
	play: async ({ args, canvas, userEvent }) => {
		const input = canvas.getByRole("textbox", { name: "Due date" });
		for (const typed of ["2 Nov", "02112026", "2026-11-02"]) {
			await userEvent.clear(input);
			await userEvent.type(input, `${typed}{Enter}`);
			await expect(input).toHaveValue("02/11/2026");
			await expect(args.onValueChange).toHaveBeenLastCalledWith(
				"2026-11-02",
				expect.objectContaining({ reason: "input-commit" }),
			);
		}
	},
});

/** Text that is not a date stays as typed, so the person can correct it. The value does not change. */
export const NotADate = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const input = canvas.getByRole("textbox", { name: "Due date" });
		await userEvent.clear(input);
		await userEvent.type(input, "next week{Enter}");
		await expect(input).toHaveValue("next week");
		await expect(input).toHaveAttribute("aria-invalid", "true");
		await expectInvalidFieldBorder(fieldOf(input));
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** Clear empties the value, puts focus in the input and hides itself without resizing the input. */
export const Clear = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const input = canvas.getByRole("textbox", { name: "Due date" });
		const { width } = input.getBoundingClientRect();
		const clear = canvas.getByRole("button", { name: "Clear date" });
		await userEvent.click(clear);
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			null,
			expect.objectContaining({ reason: "clear-press" }),
		);
		await expect(input).toHaveFocus();
		await expect(clear).not.toBeVisible();
		await expect(input.getBoundingClientRect().width).toBe(width);
	},
});

/** A weekend day keeps its place for the arrow keys and cannot be picked. The same rule marks a typed weekend. */
export const Unavailable = meta.story({
	args: { min: "2026-07-06", max: "2026-08-14", unavailable: [{ weekday: [0, 6] }] },
	render: (args) => (
		<Field className="max-w-60">
			<FieldLabel>Workshop day</FieldLabel>
			<DueDate {...args} />
			<FieldDescription>Choose a weekday before 15 August.</FieldDescription>
		</Field>
	),
	play: async ({ args, canvas, userEvent }) => {
		const input = canvas.getByRole("textbox", { name: "Workshop day" });
		await userEvent.click(canvas.getByRole("button", { name: /^Choose date/u }));
		const dialog = await screen.findByRole("dialog", { name: "Choose date" });
		await expectSettledVisible(dialog);
		const saturday = within(dialog).getByRole("gridcell", { name: /\b18 July 2026/u });
		await expect(saturday).toHaveAttribute("aria-disabled", "true");
		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		await userEvent.clear(input);
		await userEvent.type(input, "18/07/2026{Enter}");
		await expect(input).toHaveAttribute("aria-invalid", "true");
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** Two inputs share one frame and one calendar. The calendar stays open after the first day and closes after the last. */
export const Range = meta.story({
	args: { mode: "range", defaultValue: null },
	render: (args) => (
		<FieldSet className="max-w-80">
			<FieldLegend variant="label">Reporting window</FieldLegend>
			<DatePicker {...args}>
				<RangeField />
				<DatePickerHint />
				<DatePickerContent />
			</DatePicker>
		</FieldSet>
	),
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Choose date/u }));
		const dialog = await screen.findByRole("dialog", { name: "Choose dates" });
		await expectSettledVisible(dialog);
		await userEvent.click(within(dialog).getByRole("gridcell", { name: /\b13 July 2026/u }));
		await expect(dialog).toBeVisible();
		await expect(args.onValueChange).not.toHaveBeenCalled();
		await userEvent.click(within(dialog).getByRole("gridcell", { name: /\b17 July 2026/u }));
		await expectDismissed();
		await expect(canvas.getByRole("textbox", { name: "First day" })).toHaveValue("13/07/2026");
		await expect(canvas.getByRole("textbox", { name: "Last day" })).toHaveValue("17/07/2026");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			["2026-07-13", "2026-07-17"],
			expect.objectContaining({ reason: "item-press" }),
		);
	},
});

/** Two months side by side for a longer window, with presets for the usual ones. A preset closes the calendar. */
export const TwoMonthsWithPresets = meta.story({
	args: {
		mode: "range",
		months: 2,
		monthFormat: "short",
		defaultValue: ["2026-07-13", "2026-07-17"],
	},
	render: (args) => (
		<FieldSet className="max-w-80">
			<FieldLegend variant="label">Reporting window</FieldLegend>
			<DatePicker {...args}>
				<RangeField />
				<DatePickerHint />
				<DatePickerContent>
					<CalendarNavigation />
					<div className="flex flex-wrap items-start justify-center gap-6">
						<CalendarMonth />
						<CalendarMonth offset={1} />
					</div>
					<div className="mt-1 flex flex-wrap gap-1 border-t pt-2">
						<DatePickerPreset value={["2026-07-09", "2026-07-15"]}>Last 7 days</DatePickerPreset>
						<DatePickerPreset value={["2026-07-01", "2026-07-31"]}>This month</DatePickerPreset>
					</div>
				</DatePickerContent>
			</DatePicker>
		</FieldSet>
	),
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: /^Choose date/u });
		await userEvent.click(trigger);
		const dialog = await screen.findByRole("dialog", { name: "Choose dates" });
		await expectSettledVisible(dialog);
		await expect(within(dialog).getAllByRole("grid")).toHaveLength(2);
		await expect(dialog.scrollWidth).toBeLessThanOrEqual(dialog.clientWidth + 1);
		await userEvent.click(within(dialog).getByRole("button", { name: "This month" }));
		await expectDismissed();
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			["2026-07-01", "2026-07-31"],
			expect.objectContaining({ reason: "preset-press" }),
		);
		await userEvent.click(trigger);
		await expect(await screen.findByRole("button", { name: "This month" })).toHaveAttribute(
			"aria-pressed",
			"true",
		);
	},
});

function ControlledDate(args: ComponentProps<typeof DatePicker>) {
	const [value, setValue] = useState<DatePickerValue>("2026-07-16");
	return (
		<Field className="max-w-60">
			<FieldLabel>Due date</FieldLabel>
			<DueDate
				{...args}
				value={value}
				onValueChange={(next, details) => {
					args.onValueChange?.(next, details);
					setValue(next);
				}}
			/>
			<Button variant="outline" onClick={() => setValue("2026-07-15")}>
				Set to today
			</Button>
		</Field>
	);
}

/** A value from outside rewrites the text, and the calendar opens on that day. */
export const Controlled = meta.story({
	args: { defaultValue: undefined },
	render: (args) => <ControlledDate {...args} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Set to today" }));
		await expect(canvas.getByRole("textbox", { name: "Due date" })).toHaveValue("15/07/2026");
	},
});

export const Invalid = meta.story({
	render: (args) => (
		<Field className="max-w-60" invalid>
			<FieldLabel>Due date</FieldLabel>
			<DueDate {...args} />
			<FieldError match>The due date must come after the review.</FieldError>
		</Field>
	),
	play: async ({ canvas }) => {
		const input = canvas.getByRole("textbox", { name: "Due date" });
		await expect(input).toHaveAccessibleDescription(
			"DD/MM/YYYY The due date must come after the review.",
		);
		await expectInvalidFieldBorder(fieldOf(input));
	},
});

export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas }) => {
		await expectGenuinelyDisabled(canvas.getByRole("textbox", { name: "Due date" }));
		await expectGenuinelyDisabled(canvas.getByRole("button", { name: /^Choose date/u }));
	},
});

/** The calendar still opens, so a person can see the weekday, and a press on a day changes nothing. */
export const ReadOnly = meta.story({
	args: { readOnly: true },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Choose date/u }));
		const dialog = await screen.findByRole("dialog", { name: "Choose date" });
		await expectSettledVisible(dialog);
		await userEvent.click(within(dialog).getByRole("gridcell", { name: /\b17 July 2026/u }));
		await expect(canvas.getByRole("textbox", { name: "Due date" })).toHaveValue("16/07/2026");
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** The calendar lines up with the right edge of the field, and ArrowLeft moves to the next day. */
export const RightToLeft = meta.story({
	render: (args) => (
		<div dir="rtl">
			<Field className="mx-4 max-w-60">
				<FieldLabel>Due date</FieldLabel>
				<DueDate {...args} />
			</Field>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: /^Choose date/u });
		await userEvent.click(trigger);
		const dialog = await screen.findByRole("dialog", { name: "Choose date" });
		await expectSettledVisible(dialog);
		const field = fieldOf(canvas.getByRole("textbox")).getBoundingClientRect();
		await expect(Math.abs(dialog.getBoundingClientRect().right - field.right)).toBeLessThanOrEqual(
			1,
		);
		await waitFor(async () =>
			expect(within(dialog).getByRole("gridcell", { name: /\b16 July 2026/u })).toHaveFocus(),
		);
		await userEvent.keyboard("{ArrowLeft}");
		await expect(within(dialog).getByRole("gridcell", { name: /\b17 July 2026/u })).toHaveFocus();
	},
});

/** At 320 px both dates of a range are readable in the frame, and the calendar fits the screen. */
export const Reflow = meta.story({
	...Range.input,
	args: { mode: "range", defaultValue: ["2026-07-13", "2026-07-17"] },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		for (const input of canvas.getAllByRole("textbox")) {
			await expect(input.scrollWidth).toBeLessThanOrEqual(input.clientWidth);
		}
		await userEvent.click(canvas.getByRole("button", { name: /^Choose date/u }));
		const dialog = await screen.findByRole("dialog", { name: "Choose dates" });
		await expectSettledVisible(dialog);
		await expectWithinViewport(dialog);
		await expectNoPageOverflow();
	},
});
