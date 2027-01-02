import { format, setDate, startOfDay, startOfWeek, startOfMonth, subMonths } from "date-fns";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";
import { expectControlOnScreen, expectWithinViewport } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { daysBefore, STORY_NOW } from "@/stories/story-clock";

import { periodLabel } from "./activity-period";
import { ActivityPeriodPicker } from "./ActivityPeriodPicker";

const meta = preview.meta({
	component: ActivityPeriodPicker,
	parameters: { layout: "centered" },
	args: {
		period: { kind: "preset", preset: "90d" },
		onPeriodChange: fn(),
		updating: false,
	},
});

const SLACK_PX = 1;

/** Matches the name of a day in the calendar. Browsers write the weekday before it in different ways. */
const dayName = (day: Date) => new RegExp(`\\b${format(day, "d MMMM yyyy")}$`, "u");

async function openCalendar() {
	const popup = await screen.findByRole("dialog", { name: "Choose the days to count" });
	await expectSettledVisible(popup);
	return popup;
}

/** The one box that scrolls the months, so a month below the fold can be reached. */
function monthsScroller(popup: HTMLElement): HTMLElement {
	const scroller = [...popup.querySelectorAll<HTMLElement>("*")].find(
		(node) =>
			node.scrollHeight > node.clientHeight + SLACK_PX &&
			["auto", "scroll"].includes(getComputedStyle(node).overflowY),
	);
	if (scroller == null) {
		throw new Error(
			"Nothing in the calendar scrolls, so a month below the fold cannot be reached.",
		);
	}
	return scroller;
}

export const Default = meta.story({
	render: (args) => (
		<Stateful initial={args.period}>
			{(period, setPeriod) => (
				<ActivityPeriodPicker
					{...args}
					period={period}
					onPeriodChange={(next) => {
						setPeriod(next);
						args.onPeriodChange(next);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("radio", { name: "90 days" })).toHaveAttribute(
			"aria-checked",
			"true",
		);
		const week = canvas.getByRole("radio", { name: "This week" });
		await userEvent.click(week);
		await expect(week).toHaveAttribute("aria-checked", "true");
		await expect(args.onPeriodChange).toHaveBeenCalledWith({
			kind: "custom",
			from: startOfWeek(STORY_NOW, { weekStartsOn: 1 }),
			to: startOfDay(STORY_NOW),
		});
		await userEvent.click(canvas.getByRole("radio", { name: "12 months" }));
		await expect(canvas.getByRole("radio", { name: "12 months" })).toHaveAttribute(
			"aria-checked",
			"true",
		);
		await expect(args.onPeriodChange).toHaveBeenCalledWith({ kind: "preset", preset: "1y" });
	},
});

/**
 * The calendar applies a range only when asked. Closing it drops the draft, and on a wide screen
 * both months and Apply fit beside each other.
 */
export const PickCustomRange = meta.story({
	globals: { viewport: { value: "desktop" } },
	play: async ({ args, canvas, userEvent }) => {
		await expect([window.innerWidth, window.innerHeight]).toStrictEqual([1440, 900]);
		const trigger = canvas.getByRole("button", { name: "Custom period" });
		const thisMonth = startOfMonth(new Date(STORY_NOW));
		const lastMonth = subMonths(thisMonth, 1);
		const firstDay = setDate(lastMonth, 20);
		const firstDayName = dayName(firstDay);

		await userEvent.click(trigger);
		const dismissedElement = await openCalendar();
		// Opening puts the keyboard on the day grid.
		await expect(dismissedElement.contains(document.activeElement)).toBe(true);
		const dismissed = within(dismissedElement);
		const start = within(
			dismissed.getByRole("grid", { name: format(lastMonth, "MMMM yyyy") }),
		).getByRole("gridcell", { name: firstDayName });
		await userEvent.click(start);
		await expect(start).toHaveAttribute("data-range-start");
		const dismissedApply = dismissed.getByRole("button", { name: "Apply" });
		await expect(dismissedApply).toBeEnabled();
		await userEvent.keyboard("{Escape}");
		await expect(start).not.toHaveAttribute("data-range-start");
		await expect(dismissedApply).toBeDisabled();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () =>
			expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument(),
		);
		await expect(trigger).toHaveFocus();
		await expect(args.onPeriodChange).not.toHaveBeenCalled();

		await userEvent.click(trigger);
		const popupElement = await openCalendar();
		const popup = within(popupElement);
		await expect(popup.getByText("Pick the first day")).toBeVisible();
		const apply = popup.getByRole("button", { name: "Apply" });
		await expect(apply).toBeDisabled();
		const grids = popup.getAllByRole("grid");
		await expect(grids).toHaveLength(2);
		const [lastMonthGrid, thisMonthGrid] = grids;
		await expect(thisMonthGrid?.getBoundingClientRect().left).toBeGreaterThan(
			lastMonthGrid?.getBoundingClientRect().right ?? Number.POSITIVE_INFINITY,
		);
		await expectWithinViewport(popupElement);
		await expectControlOnScreen(apply);
		await userEvent.click(
			within(popup.getByRole("grid", { name: format(lastMonth, "MMMM yyyy") })).getByRole(
				"gridcell",
				{ name: firstDayName },
			),
		);
		await userEvent.click(
			within(popup.getByRole("grid", { name: format(thisMonth, "MMMM yyyy") })).getByRole(
				"gridcell",
				{ name: dayName(thisMonth) },
			),
		);
		await expect(args.onPeriodChange).not.toHaveBeenCalled();
		await userEvent.click(apply);
		await expect(args.onPeriodChange).toHaveBeenCalledWith({
			kind: "custom",
			from: firstDay,
			to: thisMonth,
		});
		// Applying closes the calendar.
		await waitFor(async () =>
			expect(screen.queryByRole("button", { name: "Apply" })).not.toBeInTheDocument(),
		);
	},
});

/** A custom period names its days on its button, and no preset is pressed. */
export const Custom = meta.story({
	args: { period: { kind: "custom", from: daysBefore(40), to: daysBefore(10) } },
	play: async ({ args, canvas }) => {
		await expect(
			canvas.getByRole("button", { name: `${periodLabel(args.period)}, custom period` }),
		).toBeVisible();
		await expect(canvas.getByRole("radio", { name: "90 days" })).toHaveAttribute(
			"aria-checked",
			"false",
		);
	},
});

/** The reads of work count at most 400 days, so a longer choice cannot be applied. */
export const TooManyDays = meta.story({
	args: { period: { kind: "custom", from: daysBefore(420), to: daysBefore(10) } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: /custom period/u }));
		await expect(await screen.findByText("Choose at most 400 days")).toBeVisible();
		await expect(screen.getByRole("button", { name: "Apply" })).toBeDisabled();
		await expect(args.onPeriodChange).not.toHaveBeenCalled();
	},
});

/** While the previous period's figures stand in, the control says so after a moment. */
export const Updating = meta.story({
	args: { updating: true },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Updating…", undefined, { timeout: 3000 })).toBeVisible();
	},
});

/**
 * On a narrow screen the presets are one select, and the custom period stays beside it. Halfway down
 * the screen, as on an activity page, the calendar keeps to the space beside its button: its months
 * scroll, and Apply stays on screen.
 */
export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	decorators: [
		(Story) => (
			<div className="pt-64">
				<Story />
			</div>
		),
	],
	play: async ({ args, canvas, userEvent }) => {
		await expect([window.innerWidth, window.innerHeight]).toStrictEqual([320, 568]);
		await expect(canvas.getByRole("combobox", { name: "Time range" })).toBeVisible();
		const trigger = canvas.getByRole("button", { name: "Custom period" });
		await expect(trigger.getBoundingClientRect().top).toBeGreaterThan(window.innerHeight / 3);
		await userEvent.click(trigger);
		const popup = await openCalendar();
		const grids = within(popup).getAllByRole("grid");
		await expect(grids).toHaveLength(2);
		for (const grid of grids) {
			await expect(grid.getBoundingClientRect().left).toBeGreaterThanOrEqual(0);
			await expect(grid.getBoundingClientRect().right).toBeLessThanOrEqual(window.innerWidth);
		}
		const apply = within(popup).getByRole("button", { name: "Apply" });
		await expectWithinViewport(popup);
		await expectControlOnScreen(apply);

		const scroller = monthsScroller(popup);
		await expect(scroller.scrollWidth).toBeLessThanOrEqual(scroller.clientWidth + SLACK_PX);
		scroller.scrollTop = scroller.scrollHeight;
		const firstDay = startOfMonth(new Date(STORY_NOW));
		const thisMonthGrid = within(popup).getByRole("grid", {
			name: format(firstDay, "MMMM yyyy"),
		});
		await waitFor(async () =>
			expect(thisMonthGrid.getBoundingClientRect().bottom).toBeLessThanOrEqual(
				scroller.getBoundingClientRect().bottom + SLACK_PX,
			),
		);
		await expectWithinViewport(thisMonthGrid);
		await expectControlOnScreen(apply);

		const first = within(thisMonthGrid).getByRole("gridcell", {
			name: dayName(firstDay),
		});
		await userEvent.click(first);
		await expect(apply).toBeEnabled();
		await expect(args.onPeriodChange).not.toHaveBeenCalled();
		await userEvent.click(apply);
		await expect(args.onPeriodChange).toHaveBeenCalledWith({
			kind: "custom",
			from: firstDay,
			to: firstDay,
		});
	},
});
