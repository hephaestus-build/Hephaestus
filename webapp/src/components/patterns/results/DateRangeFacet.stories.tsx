import { expect, fn, mocked, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { fromDateRange } from "@/lib/date-range-search";
import { stringifySearch } from "@/lib/router-search";
import { settledPopup } from "@/stories/overlay";
import { expectControlOnScreen, expectWithinViewport } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";

import { DateRangeFacet } from "./DateRangeFacet";

const meta = preview.meta({
	component: DateRangeFacet,
	parameters: { layout: "centered" },
	args: { title: "Recorded", value: undefined, onChange: fn() },
	render: (args) => (
		<Stateful initial={args.value}>
			{(value, setValue) => (
				<DateRangeFacet
					{...args}
					value={value}
					onChange={(next) => {
						setValue(next);
						args.onChange(next);
					}}
				/>
			)}
		</Stateful>
	),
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
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Recorded: From 1 Jul 2026" });
		await expect(canvas.getByText("From 1 Jul 2026")).toBeVisible();
		await userEvent.click(trigger);
		const start = await screen.findByRole("gridcell", { name: /\b1 July 2026/u });
		await waitFor(async () => expect(start).toHaveFocus());
		await userEvent.keyboard("{ArrowRight}{Enter}");
		await expect(args.onChange).toHaveBeenCalledOnce();
		const picked = mocked(args.onChange).mock.lastCall?.[0];
		await expect(stringifySearch(fromDateRange(picked))).toBe("?from=2026-07-01&to=2026-07-02");
	},
});

export const CancelUnfinishedRange = meta.story({
	args: { value: { from: new Date(2026, 6, 1), to: new Date(2026, 6, 24) } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Recorded: 1 Jul – 24 Jul 2026" }));
		const start = await screen.findByRole("gridcell", { name: /\b1 July 2026/u });
		await waitFor(async () => expect(start).toHaveFocus());
		await userEvent.keyboard("{ArrowRight}{Enter}");
		await expect(
			canvas.getByRole("button", { name: "Recorded: 2 Jul – 2 Jul 2026" }),
		).toBeVisible();
		await expect(stringifySearch(fromDateRange(mocked(args.onChange).mock.lastCall?.[0]))).toBe(
			"?from=2026-07-02&to=2026-07-02",
		);
		await userEvent.keyboard("{Escape}");
		await expect(
			canvas.getByRole("button", { name: "Recorded: 1 Jul – 24 Jul 2026" }),
		).toBeVisible();
	},
});

export const FullRange = meta.story({
	args: { title: "Composed", value: { from: new Date(2026, 6, 1), to: new Date(2026, 6, 24) } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("1 Jul – 24 Jul 2026")).toBeVisible();
		canvas.getByRole("button", { name: "Composed: 1 Jul – 24 Jul 2026" });
	},
});

export const AcrossYears = meta.story({
	args: { value: { from: new Date(2025, 11, 31), to: new Date(2026, 0, 3) } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Recorded: 31 Dec 2025 – 3 Jan 2026" }),
		).toBeVisible();
	},
});

export const OpenedCalendar = meta.story({
	play: async ({ canvas, userEvent }) => {
		const trigger = await canvas.findByRole("button", { name: "Recorded" });

		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(trigger);
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
	},
});

/**
 * Without "Clear dates" a range can be replaced by picking another but never removed, leaving an
 * operator who narrowed to one week no way back short of the "Clear" of the toolbar, which removes every filter.
 */
export const ClearAPickedRange = meta.story({
	args: { value: { from: new Date(2026, 6, 1), to: new Date(2026, 6, 24) } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(await canvas.findByRole("button", { name: /^Recorded:/u }));
		await userEvent.click(await screen.findByRole("button", { name: "Clear dates" }));
		await expect(args.onChange).toHaveBeenCalledWith(undefined);
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Recorded" })).toHaveFocus(),
		);
	},
});

export const Reflow = meta.story({
	args: { value: { from: new Date(2026, 7, 1), to: new Date(2026, 7, 24) } },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ args, canvas, userEvent }) => {
		await expect([window.innerWidth, window.innerHeight]).toStrictEqual([320, 568]);
		await userEvent.click(canvas.getByRole("button", { name: "Recorded: 1 Aug – 24 Aug 2026" }));
		const popup = await settledPopup();
		const clear = within(popup).getByRole("button", { name: "Clear dates" });
		await expectWithinViewport(popup);
		await expectControlOnScreen(clear);
		await userEvent.click(clear);
		await expect(args.onChange).toHaveBeenCalledWith(undefined);
	},
});

/** A long title in a narrow column wraps the range. Nothing leaves the trigger. */
export const NarrowTrigger = meta.story({
	args: {
		title: "Last delivered",
		value: { from: new Date(2025, 11, 31), to: new Date(2026, 0, 3) },
	},
	decorators: [
		(Story) => (
			<div className="w-56">
				<Story />
			</div>
		),
	],
	play: async ({ canvas }) => {
		const trigger = canvas.getByRole("button", {
			name: "Last delivered: 31 Dec 2025 – 3 Jan 2026",
		});
		await expect(trigger.scrollWidth).toBeLessThanOrEqual(trigger.clientWidth);
		const range = canvas.getByText("31 Dec 2025 – 3 Jan 2026");
		await expect(range.scrollWidth).toBeLessThanOrEqual(range.clientWidth);
		await expect(range.scrollHeight).toBeLessThanOrEqual(range.clientHeight);
	},
});

export const NothingToClear = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(await canvas.findByRole("button", { name: "Recorded" }));
		await screen.findByRole("grid");
		await expect(screen.queryByRole("button", { name: "Clear dates" })).not.toBeInTheDocument();
	},
});

/**
 * Every date this control filters already happened, so the calendar ends today: the next month is
 * out of reach and no later day can be picked.
 */
export const EndsToday = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(await canvas.findByRole("button", { name: "Recorded" }));
		await screen.findByRole("grid");
		await expect(screen.getByRole("button", { name: /next month/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});
