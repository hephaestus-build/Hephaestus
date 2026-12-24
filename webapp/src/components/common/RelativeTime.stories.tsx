import { expect, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectSettledVisible } from "@/stories/overlay";

import { daysBefore, minutesAfter, minutesBefore } from "@/stories/story-clock";
import { RelativeTime } from "./RelativeTime";

const meta = preview.meta({
	component: RelativeTime,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { value: minutesBefore(4) },
});

export const Default = meta.story();

export const HoverRevealsAbsoluteTime = meta.story({
	args: { value: daysBefore(12) },
	play: async ({ canvas }) => {
		const trigger = canvas.getByText("12 days ago");
		await userEvent.hover(trigger);
		await expectSettledVisible(
			await screen.findByText(/^\d{1,2} \p{L}+ \d{4}, \d{2}:\d{2}:\d{2}$/u),
		);
	},
});

/** An event that arrived after the last tick of the page's clock is newer than that clock. */
export const NewerThanThePageClock = meta.story({
	args: { value: minutesAfter(1 / 3) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("less than a minute ago")).toBeVisible();
	},
});

/** Only `upcoming` lets a time read as later than now. */
export const Upcoming = meta.story({
	args: { value: minutesAfter(30), upcoming: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("in 30 minutes")).toBeVisible();
	},
});

export const Fresh = meta.story({ args: { value: minutesBefore(4), tone: "fresh" } });

export const Stale = meta.story({
	args: { value: minutesBefore(180), tone: "stale" },
	play: async ({ canvas }) => {
		canvas.getByRole("button", { name: /stale/iu });
	},
});

export const VeryStale = meta.story({
	args: { value: minutesBefore(60 * 24 * 9), tone: "veryStale" },
	play: async ({ canvas }) => {
		canvas.getByRole("button", { name: /very stale/iu });
	},
});

export const UnknownCadence = meta.story({ args: { value: minutesBefore(600), tone: "unknown" } });

export const Never = meta.story({
	args: { value: undefined },
	play: async ({ canvas }) => {
		canvas.getByText("–");
	},
});

export const CustomFallback = meta.story({
	args: { value: null, fallback: "not tracked" },
});

/**
 * The generated client does not revive dates: the wire type says `Date`, runtime hands you an ISO
 * string. Trusting the type renders "Invalid Date" in production and passes in Storybook.
 */
export const WireString = meta.story({
	args: { value: daysBefore(12).toISOString() },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/invalid date/iu)).not.toBeInTheDocument();
	},
});

export const InvalidValue = meta.story({ args: { value: "not-a-date" } });

export const WithoutTooltip = meta.story({
	args: { value: minutesBefore(45), tooltip: false, tone: "stale" },
});

export const AllTones = meta.story({
	// Five fixed tones side by side, so there is no single `value` for the control to act on.
	parameters: { controls: { disable: true } },
	render: () => (
		<dl className="grid grid-cols-[8rem_1fr] gap-x-6 gap-y-2 text-sm">
			<dt className="text-muted-foreground">fresh</dt>
			<dd>
				<RelativeTime value={minutesBefore(3)} tone="fresh" />
			</dd>
			<dt className="text-muted-foreground">stale</dt>
			<dd>
				<RelativeTime value={minutesBefore(200)} tone="stale" />
			</dd>
			<dt className="text-muted-foreground">veryStale</dt>
			<dd>
				<RelativeTime value={minutesBefore(60 * 24 * 12)} tone="veryStale" />
			</dd>
			<dt className="text-muted-foreground">unknown</dt>
			<dd>
				<RelativeTime value={minutesBefore(90)} tone="unknown" />
			</dd>
			<dt className="text-muted-foreground">never</dt>
			<dd>
				<RelativeTime value={undefined} tone="never" fallback="Never synced" />
			</dd>
		</dl>
	),
});
