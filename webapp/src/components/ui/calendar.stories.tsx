import { calendar } from "@ui-sdk/core/calendar";
import { checkDirection } from "@ui-sdk/core/testing";
import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Calendar, calendarDefaults, CalendarMonth, CalendarNavigation } from "./calendar";

const meta = preview.meta({
	component: Calendar,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: {
		...calendarDefaults,
		mode: "range",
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
		await checkDirection(
			calendar,
			{ today: "2026-07-15" },
			`<root><grid><week>
				<day value="2026-07-14">14</day>
				<day value="2026-07-15">15</day>
				<day value="2026-07-16">16</day>
			</week></grid></root>`,
		);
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
