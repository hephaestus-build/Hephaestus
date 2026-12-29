import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Calendar, CalendarMonth, CalendarNavigation } from "./calendar";

const meta = preview.meta({
	component: Calendar,
	subcomponents: { CalendarNavigation, CalendarMonth },
	parameters: {
		layout: "centered",
		controls: {
			include: ["locale", "weekStartsOn", "fixedWeeks", "showOutsideDays", "disabled", "readOnly"],
		},
	},
	argTypes: {
		locale: { control: "select", options: ["en-GB", "en-US", "de-DE", "fr-FR"] },
		weekStartsOn: {
			control: { type: "inline-radio", labels: { 0: "Sunday", 1: "Monday", 6: "Saturday" } },
			options: [0, 1, 6],
		},
	},
	args: {
		mode: "range",
		locale: "en-GB",
		weekStartsOn: 0,
		fixedWeeks: false,
		showOutsideDays: true,
		disabled: false,
		readOnly: false,
		today: "2026-07-15",
		onAnchorChange: fn(),
		onValueChange: fn(),
	},
	render: (args) => (
		<Calendar {...args}>
			<CalendarNavigation />
			<CalendarMonth />
		</Calendar>
	),
});

/** Pick a start and end date. Press Escape after the first pick to start over. */
export const KeyboardNavigation = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const grid = canvas.getByRole("grid", { name: "July 2026" });
		await expect(grid).toHaveAttribute("aria-multiselectable", "true");
		await expect(
			within(grid)
				.getAllByRole("columnheader")
				.map((header) => header.getAttribute("aria-label")),
		).toEqual(["Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday"]);
		const today = within(grid).getByRole("gridcell", { name: /\b15 July 2026/u });
		await expect(
			within(grid)
				.getAllByRole("gridcell")
				.filter((day) => day.tabIndex === 0),
		).toEqual([today]);
		canvas.getByRole("button", { name: "Next month" }).focus();
		await userEvent.tab();
		await expect(today).toHaveFocus();
		const moves = [
			["{ArrowRight}", /\b16 July 2026/u],
			["{ArrowDown}", /\b23 July 2026/u],
			["{ArrowLeft}", /\b22 July 2026/u],
			["{ArrowUp}", /\b15 July 2026/u],
			["{Home}", /\b12 July 2026/u],
			["{End}", /\b18 July 2026/u],
			["{PageUp}", /\b18 June 2026/u],
			["{PageDown}", /\b18 July 2026/u],
		] as const;
		for (const [key, name] of moves) {
			await userEvent.keyboard(key);
			await expect(await canvas.findByRole("gridcell", { name })).toHaveFocus();
		}

		await userEvent.keyboard("{Enter}{ArrowRight}");
		await expect(canvas.getByRole("gridcell", { name: /\b18 July 2026/u })).toHaveAttribute(
			"data-range-start",
		);
		await userEvent.keyboard("{Escape}");
		await expect(canvas.getByRole("gridcell", { name: /\b18 July 2026/u })).not.toHaveAttribute(
			"data-range-start",
		);
		await expect(args.onAnchorChange).toHaveBeenLastCalledWith(
			null,
			expect.objectContaining({ reason: "escape-key" }),
		);
		await expect(args.onValueChange).not.toHaveBeenCalled();

		await userEvent.keyboard("{Enter}{ArrowRight}{ArrowRight}{Enter}");
		await expect(canvas.getByRole("gridcell", { name: /\b19 July 2026/u })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(canvas.getByRole("gridcell", { name: /\b20 July 2026/u })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(canvas.getByRole("gridcell", { name: /\b21 July 2026/u })).toHaveAttribute(
			"aria-selected",
			"true",
		);
		await expect(canvas.getByRole("gridcell", { name: /\b22 July 2026/u })).toHaveAttribute(
			"aria-selected",
			"false",
		);
	},
});

export const RightToLeft = meta.story({
	args: { dir: "rtl" },
	play: async ({ canvas, userEvent }) => {
		const today = canvas.getByRole("gridcell", { name: /\b15 July 2026/u });
		today.focus();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(canvas.getByRole("gridcell", { name: /\b16 July 2026/u })).toHaveFocus();
		await userEvent.keyboard("{ArrowDown}");
		await expect(canvas.getByRole("gridcell", { name: /\b23 July 2026/u })).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}{ArrowUp}");
		await expect(today).toHaveFocus();
	},
});

/** An unavailable day keeps its place in keyboard navigation, but Enter cannot start a range. */
export const Unavailable = meta.story({
	args: { unavailable: ["2026-07-16"] },
	play: async ({ canvas, userEvent, args }) => {
		const today = canvas.getByRole("gridcell", { name: /\b15 July 2026/u });
		today.focus();
		await userEvent.keyboard("{ArrowRight}");
		const day = canvas.getByRole("gridcell", { name: /\b16 July 2026/u });
		await expect(day).toHaveFocus();
		await expect(day).toHaveAttribute("aria-disabled", "true");
		await expect(getComputedStyle(day).textDecorationLine).toContain("line-through");
		await userEvent.keyboard("{Enter}");
		await expect(args.onAnchorChange).not.toHaveBeenCalled();
		await expect(args.onValueChange).not.toHaveBeenCalled();
	},
});

/** A completed range keeps a visible focus outline on the selected endpoint. */
export const DarkMode = meta.story({
	args: { defaultValue: ["2026-07-13", "2026-07-17"] },
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		const first = canvas.getByRole("gridcell", { name: /\b13 July 2026/u });
		first.focus();
		await expect(first).toHaveAttribute("aria-selected", "true");
		await expect(getComputedStyle(first).outlineColor).not.toBe(
			getComputedStyle(first).backgroundColor,
		);
	},
});
