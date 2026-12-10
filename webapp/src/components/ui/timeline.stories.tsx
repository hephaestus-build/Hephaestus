import type { ReactNode } from "react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Timeline,
	TimelineConnector,
	TimelineItem,
	TimelineMarker,
	TimelineTime,
	TimelineTitle,
} from "@/components/ui/timeline";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Timeline,
	tags: ["autodocs"],
	parameters: { layout: "padded" },
	args: { "aria-label": "Activity" },
});

interface Event {
	title: ReactNode;
	dateTime: string;
	time: string;
}

const events: Event[] = [
	{ title: "Pull request merged", dateTime: "2026-11-10T14:32", time: "10 Nov, 2:32 pm" },
	{ title: "Review requested", dateTime: "2026-11-09T17:05", time: "9 Nov, 5:05 pm" },
	{ title: "Branch pushed", dateTime: "2026-11-09T09:12", time: "9 Nov, 9:12 am" },
];

/** A vertical rail: the dot sits on the line, and each event reads as its title, then its date. */
function Events({ items = events }: { items?: Event[] }) {
	return items.map((event, index) => (
		<TimelineItem key={event.dateTime} className="flex gap-3 pb-4">
			<div className="flex flex-col items-center">
				<TimelineMarker />
				{index < items.length - 1 && <TimelineConnector className="min-h-6 flex-1" />}
			</div>
			<div className="flex flex-col gap-0.5">
				<TimelineTitle className="text-sm font-medium">{event.title}</TimelineTitle>
				<TimelineTime dateTime={event.dateTime}>{event.time}</TimelineTime>
			</div>
		</TimelineItem>
	));
}

/**
 * A list of dated events with one tab stop: Tab lands on the first event, Down and Up move between
 * events, Home and End jump to the ends, and an event is named by its title and described by its date.
 */
export const Default = meta.story({
	render: (args) => (
		<Timeline {...args}>
			<Events />
		</Timeline>
	),
	play: async ({ canvas, userEvent }) => {
		const list = canvas.getByRole("list", { name: "Activity" });
		const [first, second, third] = within(list).getAllByRole("listitem");
		await expect(within(list).getAllByRole("listitem")).toHaveLength(3);
		await expect(first).toHaveAccessibleName("Pull request merged");
		await expect(first).toHaveAccessibleDescription("10 Nov, 2:32 pm");
		await expect(first?.querySelector("time")).toHaveAttribute("datetime", "2026-11-10T14:32");

		await userEvent.tab();
		await expect(first).toHaveFocus();
		await userEvent.keyboard("{ArrowDown}");
		await expect(second).toHaveFocus();
		await userEvent.keyboard("{End}");
		await expect(third).toHaveFocus();
		await userEvent.keyboard("{ArrowDown}");
		await expect(first).toHaveFocus();
		await userEvent.keyboard("{ArrowUp}");
		await expect(third).toHaveFocus();
		await userEvent.keyboard("{Home}");
		await expect(first).toHaveFocus();
		// One tab stop for the whole timeline: only the event that holds focus is in the tab order.
		await expect(
			within(list)
				.getAllByRole("listitem")
				.filter((item) => item.tabIndex === 0),
		).toHaveLength(1);
		// The marker and the connector are for the eye only.
		for (const decoration of list.querySelectorAll(
			'[data-slot="timeline-marker"], [data-slot="timeline-connector"]',
		)) {
			await expect(decoration).toHaveAttribute("aria-hidden", "true");
		}
		await expectNoPageOverflow();
	},
});

/**
 * Links and buttons inside an event stay in the tab order: Tab goes from an event to its controls,
 * and arrow keys pressed on a control stay with it. Focus returns to the event it left.
 */
export const ControlsInsideEvents = meta.story({
	render: (args) => (
		<Timeline {...args}>
			<TimelineItem className="flex flex-col gap-1 pb-4">
				<TimelineTitle className="text-sm font-medium">
					<a href="#pr-17">Pull request #17</a>
				</TimelineTitle>
				<TimelineTime dateTime="2026-11-10T14:32">10 Nov, 2:32 pm</TimelineTime>
				<button type="button" className="w-fit text-sm underline">
					Open the observation
				</button>
			</TimelineItem>
			<TimelineItem className="flex flex-col gap-1 pb-4">
				<TimelineTitle className="text-sm font-medium">
					<a href="#pr-20">Pull request #20</a>
				</TimelineTitle>
				<TimelineTime dateTime="2026-11-09T17:05">9 Nov, 5:05 pm</TimelineTime>
				<button type="button" className="w-fit text-sm underline">
					Open the observation
				</button>
			</TimelineItem>
		</Timeline>
	),
	play: async ({ canvas, userEvent }) => {
		const [first, second] = canvas.getAllByRole("listitem");
		const [firstLink, secondLink] = canvas.getAllByRole("link");
		const [firstButton, secondButton] = canvas.getAllByRole("button");
		await userEvent.tab();
		await expect(first).toHaveFocus();
		await userEvent.keyboard("{ArrowDown}");
		await expect(second).toHaveFocus();
		// From the second event, Tab reaches the link and the button inside it, and then leaves.
		await userEvent.tab();
		await expect(secondLink).toHaveFocus();
		await userEvent.keyboard("{ArrowUp}");
		await expect(secondLink).toHaveFocus();
		await userEvent.tab();
		await expect(secondButton).toHaveFocus();
		await userEvent.keyboard("{ArrowUp}");
		await expect(secondButton).toHaveFocus();
		// The controls of the event that was not focused stay reachable by keyboard too.
		await expect(firstLink?.tabIndex).toBe(0);
		await expect(firstButton?.tabIndex).toBe(0);
		// Shift+Tab walks back to the event, and the arrows move again from there.
		await userEvent.tab({ shift: true });
		await userEvent.tab({ shift: true });
		await expect(second).toHaveFocus();
		await userEvent.keyboard("{ArrowUp}");
		await expect(first).toHaveFocus();
	},
});

/** A row: Right and Left move between events, and stop at the ends with `loop` off. */
export const Horizontal = meta.story({
	args: { orientation: "horizontal", loop: false, "aria-label": "Roadmap" },
	render: (args) => (
		<Timeline {...args}>
			{[
				{ title: "Kickoff", dateTime: "2026-01", time: "January" },
				{ title: "Beta", dateTime: "2026-06", time: "June" },
				{ title: "Launch", dateTime: "2026-09", time: "September" },
			].map((event) => (
				<TimelineItem key={event.dateTime} className="flex flex-1 flex-col items-center gap-1">
					<div className="flex w-full items-center">
						<TimelineMarker />
						<TimelineConnector className="flex-1" />
					</div>
					<TimelineTitle className="text-sm font-medium">{event.title}</TimelineTitle>
					<TimelineTime dateTime={event.dateTime}>{event.time}</TimelineTime>
				</TimelineItem>
			))}
		</Timeline>
	),
	play: async ({ canvas, userEvent }) => {
		const [kickoff, beta, launch] = canvas.getAllByRole("listitem");
		await userEvent.tab();
		await expect(kickoff).toHaveFocus();
		await userEvent.keyboard("{ArrowDown}");
		await expect(kickoff).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(beta).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}{ArrowRight}");
		await expect(launch).toHaveFocus();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(beta).toHaveFocus();
	},
});

/** Right to left swaps the horizontal arrows: Left goes to the next event. */
export const RightToLeft = meta.story({
	args: { orientation: "horizontal", "aria-label": "خريطة الطريق" },
	render: (args) => (
		<div dir="rtl" lang="ar">
			<Timeline {...args}>
				{[
					{ title: "البداية", dateTime: "2026-01", time: "يناير" },
					{ title: "الإطلاق", dateTime: "2026-09", time: "سبتمبر" },
				].map((event) => (
					<TimelineItem key={event.dateTime} className="flex flex-1 flex-col items-center gap-1">
						<TimelineMarker />
						<TimelineTitle className="text-sm font-medium">{event.title}</TimelineTitle>
						<TimelineTime dateTime={event.dateTime}>{event.time}</TimelineTime>
					</TimelineItem>
				))}
			</Timeline>
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		const [start, launch] = canvas.getAllByRole("listitem");
		await userEvent.tab();
		await expect(start).toHaveFocus();
		await userEvent.keyboard("{ArrowLeft}");
		await expect(launch).toHaveFocus();
		await userEvent.keyboard("{ArrowRight}");
		await expect(start).toHaveFocus();
	},
});

/** A dashed connector says the line goes on past the last event. */
export const DashedConnector = meta.story({
	render: (args) => (
		<Timeline {...args}>
			<TimelineItem className="flex gap-3">
				<div className="flex flex-col items-center">
					<TimelineMarker />
					<TimelineConnector edge="dashed" className="min-h-10 flex-1" />
				</div>
				<div className="flex flex-col gap-0.5">
					<TimelineTitle className="text-sm font-medium">Pull request merged</TimelineTitle>
					<TimelineTime dateTime="2026-11-10T14:32">10 Nov, 2:32 pm</TimelineTime>
				</div>
			</TimelineItem>
		</Timeline>
	),
	play: async ({ canvas }) => {
		const connector = canvas
			.getByRole("listitem")
			.querySelector('[data-slot="timeline-connector"]');
		await expect(connector).toBeVisible();
		await expect(getComputedStyle(connector ?? document.body).borderLeftStyle).toBe("dashed");
	},
});

export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

export const Reflow = meta.story({
	...Default.input,
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
});
