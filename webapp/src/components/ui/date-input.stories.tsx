import { useState } from "react";
import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { DateInput } from "@/components/ui/date-input";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { paintedLayers } from "@/stories/focus";
import { expectNoPageOverflow } from "@/stories/reflow";
import { themeColor } from "@/stories/theme-color";
import { expectInvalidFieldBorder } from "@/test/controls";

/**
 * A group of spin buttons (APG), one for each part of a day, in the order of the locale. The value is an ISO string such as `2026-11-02`,
 * or `null` until every part holds a number. Every story sits in a `Field`, which gives the group its accessible name, and uses `en-US` so the order is month, day, year.
 */
const meta = preview.meta({
	component: DateInput,
	tags: ["autodocs"],
	parameters: { layout: "padded" },
	args: { defaultValue: "2026-11-02", locale: "en-US", onValueChange: fn() },
	render: (args) => (
		<Field className="max-w-60">
			<FieldLabel>First day (UTC)</FieldLabel>
			<DateInput {...args} />
		</Field>
	),
});

/** The role, the name, the parts, the border and the focus ring; a typed digit reaches the callback with the whole day. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "First day (UTC)" });
		await expect(canvas.getByRole("spinbutton", { name: "month" })).toHaveValue("11");
		await expect(canvas.getByRole("spinbutton", { name: "day" })).toHaveValue("02");
		await expect(canvas.getByRole("spinbutton", { name: "year" })).toHaveValue("2026");
		await expect(getComputedStyle(group).borderBottomColor).toBe(
			themeColor(group, "control-edge", "border-top-color"),
		);
		await userEvent.tab();
		await expect(canvas.getByRole("spinbutton", { name: "month" })).toHaveFocus();
		await waitFor(async () => {
			await expect(paintedLayers(getComputedStyle(group).boxShadow).length).toBeGreaterThan(0);
		});
		await userEvent.keyboard("{ArrowUp}");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(
			"2026-12-02",
			expect.objectContaining({ reason: "step-key" }),
		);
	},
});

export const DarkMode = meta.story({
	...Default.input,
	tags: ["!dev", "!autodocs"],
	globals: { theme: "dark" },
});

/** The label names the group and a click on it moves focus to the first part; the description is announced with it. */
export const InAField = meta.story({
	render: (args) => (
		<Field className="max-w-60">
			<FieldLabel>Use allowed through (UTC)</FieldLabel>
			<DateInput {...args} />
			<FieldDescription>After this day the dataset must be deleted.</FieldDescription>
		</Field>
	),
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "Use allowed through (UTC)" });
		await userEvent.click(canvas.getByText("Use allowed through (UTC)"));
		await expect(canvas.getByRole("spinbutton", { name: "month" })).toHaveFocus();
		await expect(group).toHaveAccessibleDescription("After this day the dataset must be deleted.");
	},
});

/** Arrows move between the parts and step them, digits fill a part and move on, and Backspace empties a part. */
export const Keyboard = meta.story({
	tags: ["!dev", "!autodocs"],
	args: { defaultValue: "2026-11-02" },
	play: async ({ args, canvas, userEvent }) => {
		const month = canvas.getByRole("spinbutton", { name: "month" });
		const day = canvas.getByRole("spinbutton", { name: "day" });
		const year = canvas.getByRole("spinbutton", { name: "year" });
		await userEvent.tab();
		await userEvent.keyboard("{ArrowDown}");
		await expect(month).toHaveValue("10");
		await userEvent.keyboard("{ArrowRight}");
		await expect(day).toHaveFocus();
		await userEvent.keyboard("{ArrowUp}");
		await expect(day).toHaveValue("03");
		await userEvent.keyboard("{ArrowRight}{ArrowLeft}");
		await expect(day).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(year).toHaveFocus();
		await userEvent.keyboard("{Backspace}");
		await expect(year).toHaveValue("");
		await expect(args.onValueChange).toHaveBeenLastCalledWith(null, expect.anything());
		await userEvent.keyboard("2027");
		await expect(year).toHaveValue("2027");
		await expect(args.onValueChange).toHaveBeenLastCalledWith("2027-10-03", expect.anything());
		await userEvent.click(month);
		await userEvent.keyboard("12");
		await expect(month).toHaveValue("12");
		await expect(day).toHaveFocus();
		await userEvent.keyboard("25");
		await expect(args.onValueChange).toHaveBeenLastCalledWith("2027-12-25", expect.anything());
	},
});

/** Typing a whole day into an empty field reports it once, whole. */
export const TypeADay = meta.story({
	tags: ["!dev", "!autodocs"],
	args: { defaultValue: null },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByText("First day (UTC)"));
		await userEvent.keyboard("04012026");
		await expect(args.onValueChange).toHaveBeenCalledTimes(1);
		await expect(args.onValueChange).toHaveBeenLastCalledWith("2026-04-01", expect.anything());
	},
});

/** A day outside `min` and `max` is marked and kept as typed: the field never changes it, so the form can say why it is wrong. */
export const OutOfRangeIsKept = meta.story({
	args: { min: "2026-01-01", max: "2026-12-31", defaultValue: "2026-06-15" },
	play: async ({ args, canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "First day (UTC)" });
		const year = canvas.getByRole("spinbutton", { name: "year" });
		await expect(group).not.toHaveAttribute("data-invalid");
		await userEvent.click(year);
		await userEvent.keyboard("2027");
		await expect(year).toHaveValue("2027");
		await expect(args.onValueChange).toHaveBeenLastCalledWith("2027-06-15", expect.anything());
		await expect(group).toHaveAttribute("data-invalid");
		await userEvent.keyboard("{Tab}");
		await expect(year).toHaveValue("2027");
	},
});

function Controlled(args: React.ComponentProps<typeof DateInput>) {
	const [draft, setDraft] = useState("2026-04-01");
	return (
		<Field className="max-w-60">
			<FieldLabel>First day (UTC)</FieldLabel>
			<DateInput
				{...args}
				value={draft || null}
				onValueChange={(next, details) => {
					args.onValueChange?.(next, details);
					setDraft(next ?? "");
				}}
			/>
			<FieldDescription>Draft: {draft === "" ? "empty" : draft}</FieldDescription>
		</Field>
	);
}

/** A caller that keeps `""` for an empty day maps it at the boundary, and a half-typed day reads as empty. */
export const ControlledWithEmptyString = meta.story({
	render: (args) => <Controlled {...args} />,
	play: async ({ canvas, userEvent }) => {
		const day = canvas.getByRole("spinbutton", { name: "day" });
		await expect(canvas.getByText("Draft: 2026-04-01")).toBeVisible();
		await userEvent.click(day);
		await userEvent.keyboard("{Delete}");
		await expect(canvas.getByText("Draft: empty")).toBeVisible();
		await userEvent.keyboard("15");
		await expect(canvas.getByText("Draft: 2026-04-15")).toBeVisible();
	},
});

/** The same day in German order: day, month, year. */
export const Locale = meta.story({
	args: { locale: "de-DE" },
	play: async ({ canvas }) => {
		const parts = canvas.getAllByRole("spinbutton");
		await expect(parts.map((part) => part.getAttribute("aria-label") ?? "")).toHaveLength(3);
		await expect(parts[0]).toHaveValue("02");
		await expect(parts[1]).toHaveValue("11");
		await expect(parts[2]).toHaveValue("2026");
	},
});

/** A disabled field takes no focus and no key. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas, userEvent }) => {
		const group = canvas.getByRole("group", { name: "First day (UTC)" });
		await expect(group).toHaveAttribute("data-disabled");
		await userEvent.tab();
		await expect(canvas.getByRole("spinbutton", { name: "month" })).not.toHaveFocus();
	},
});

/** An invalid field is marked, and its error is part of its description. */
export const Invalid = meta.story({
	render: (args) => (
		<Field className="max-w-60" invalid>
			<FieldLabel>Last day (UTC)</FieldLabel>
			<DateInput {...args} />
			<FieldError match>The last day cannot come before the first day.</FieldError>
		</Field>
	),
	play: async ({ canvas }) => {
		const group = canvas.getByRole("group", { name: "Last day (UTC)" });
		await expect(group).toHaveAccessibleDescription(
			"The last day cannot come before the first day.",
		);
		await expect(group).toHaveAttribute("aria-invalid", "true");
		await expectInvalidFieldBorder(group);
	},
});

/** At 320 px the field fits the page without a horizontal scroll. */
export const Reflow = meta.story({
	...Default.input,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "First day (UTC)" })).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** The locale gives the order even when the surrounding page runs right to left. */
export const RightToLeft = meta.story({
	decorators: [
		(Story) => (
			<div dir="rtl">
				<Story />
			</div>
		),
	],
	play: async ({ canvas, userEvent }) => {
		const month = canvas.getByRole("spinbutton", { name: "month" });
		const day = canvas.getByRole("spinbutton", { name: "day" });
		await expect(month.getBoundingClientRect().left).toBeLessThan(day.getBoundingClientRect().left);
		await userEvent.tab();
		await expect(month).toHaveFocus();
		await expect(getComputedStyle(month).backgroundColor).toBe(themeColor(month, "primary"));
	},
});
