import {
	CheckIcon,
	GitMergeIcon,
	GitPullRequestIcon,
	GitCommitHorizontalIcon,
	Clock3Icon,
	CalendarDaysIcon,
} from "lucide-react";
import { useState } from "react";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { Button } from "@/components/ui/button";

import {
	Timeline,
	TimelineConnector,
	TimelineDescription,
	TimelineItem,
	TimelineMarker,
	TimelineTime,
	TimelineTitle,
} from "@/components/ui/timeline";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Timeline,
	subcomponents: {
		TimelineConnector,
		TimelineDescription,
		TimelineItem,
		TimelineMarker,
		TimelineTime,
		TimelineTitle,
	},
	parameters: { layout: "padded", controls: { include: ["orientation", "loop"] } },
	argTypes: { orientation: { control: "inline-radio", options: ["vertical", "horizontal"] } },
	decorators: [
		(Story) => (
			<div className="mx-auto w-full max-w-xl">
				<Story />
			</div>
		),
	],
	args: { orientation: "vertical", loop: true, "aria-label": "Activity" },
});

const events = [
	{
		title: "Pull request merged",
		dateTime: "2026-11-10T14:32",
		time: "10 Nov, 2:32 pm",
		icon: GitMergeIcon,
		detail: "The fix for expired invitation links is on the main branch.",
	},
	{
		title: "Review requested",
		dateTime: "2026-11-09T17:05",
		time: "9 Nov, 5:05 pm",
		icon: GitPullRequestIcon,
		detail: "Mina asked Ellis to check the new sign-in flow.",
	},
	{
		title: "Branch pushed",
		dateTime: "2026-11-09T09:12",
		time: "9 Nov, 9:12 am",
		icon: GitCommitHorizontalIcon,
		detail: "Added a test for opening an expired link.",
	},
];

function Events() {
	return events.map(({ icon: Icon, ...event }) => (
		<TimelineItem key={event.dateTime}>
			<TimelineMarker variant="icon">
				<Icon aria-hidden />
			</TimelineMarker>
			<TimelineConnector />
			<TimelineTitle>{event.title}</TimelineTitle>
			<TimelineTime dateTime={event.dateTime}>{event.time}</TimelineTime>
			<TimelineDescription>{event.detail}</TimelineDescription>
		</TimelineItem>
	));
}

/** Tab once to enter the history. Up and Down move between events. Home and End jump to the ends. */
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
		await expect(first).toHaveAccessibleDescription(
			"10 Nov, 2:32 pm The fix for expired invitation links is on the main branch.",
		);
		await expect(first?.querySelector("time")).toHaveAttribute("datetime", "2026-11-10T14:32");

		await userEvent.tab();
		await expect(first).toHaveFocus();
		const firstMarker = list.querySelector("[data-slot=timeline-marker]");
		if (!firstMarker) {
			throw new Error("Missing first event marker");
		}
		await expect(getComputedStyle(firstMarker).outlineStyle).toBe("solid");
		const title = canvas.getByText("Pull request merged").getBoundingClientRect();
		const marker = firstMarker.getBoundingClientRect();
		await expect(marker.top + marker.height / 2).toBeCloseTo(title.top + title.height / 2, 0);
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

function ReviewEvent({
	number,
	time,
	dateTime,
	detail,
}: {
	number: number;
	time: string;
	dateTime: string;
	detail: string;
}) {
	const [expanded, setExpanded] = useState(false);
	return (
		<TimelineItem id={`pr-${number}`}>
			<TimelineMarker />
			<TimelineConnector />
			<TimelineTitle>
				<a href={`#pr-${number}`} className="text-highlight hover:underline">
					Pull request #{number}
				</a>
			</TimelineTitle>
			<TimelineTime dateTime={dateTime}>{time}</TimelineTime>
			<Button
				variant="outline"
				size="sm"
				className="mt-1 w-fit"
				aria-expanded={expanded}
				onClick={() => setExpanded(!expanded)}
			>
				{expanded ? "Hide observation" : "Show observation"}
			</Button>
			{expanded && <TimelineDescription>{detail}</TimelineDescription>}
		</TimelineItem>
	);
}

/** Tab reaches the controls inside an event. Their keyboard commands stay with the control. */
export const ControlsInsideEvents = meta.story({
	render: (args) => (
		<Timeline {...args}>
			<ReviewEvent
				number={17}
				dateTime="2026-11-10T14:32"
				time="10 Nov, 2:32 pm"
				detail="The new test covers an expired link."
			/>
			<ReviewEvent
				number={20}
				dateTime="2026-11-09T17:05"
				time="9 Nov, 5:05 pm"
				detail="The description explains why the sign-in flow changed."
			/>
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
		await userEvent.keyboard("{Enter}");
		await expect(
			canvas.getByText("The description explains why the sign-in flow changed."),
		).toBeVisible();
		await userEvent.keyboard("{Enter}");
		await expect(
			canvas.queryByText("The description explains why the sign-in flow changed."),
		).toBeNull();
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

function center(element: Element) {
	const box = element.getBoundingClientRect();
	return box.left + box.width / 2;
}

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
				<TimelineItem key={event.dateTime}>
					<TimelineMarker />
					<TimelineConnector />
					<TimelineTitle>{event.title}</TimelineTitle>
					<TimelineTime dateTime={event.dateTime}>{event.time}</TimelineTime>
				</TimelineItem>
			))}
		</Timeline>
	),
	play: async ({ canvas, userEvent }) => {
		const [kickoff, beta, launch] = canvas.getAllByRole("listitem");
		const markers = canvas.getByRole("list").querySelectorAll("[data-slot=timeline-marker]");
		const connectors = canvas.getByRole("list").querySelectorAll("[data-slot=timeline-connector]");
		await expect(connectors[2]).not.toBeVisible();
		for (const marker of markers) {
			const label = marker.parentElement?.querySelector("[data-slot=timeline-title]");
			if (!label) {
				throw new Error("Missing milestone title");
			}
			await expect(center(marker)).toBeCloseTo(center(label), 0);
		}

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
					<TimelineItem key={event.dateTime}>
						<TimelineMarker />
						<TimelineConnector />
						<TimelineTitle>{event.title}</TimelineTitle>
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

/** The active milestone takes the first tab stop. The labels also identify each status without color. */
export const Milestones = meta.story({
	args: { "aria-label": "Release schedule", loop: false },
	render: (args) => (
		<Timeline {...args}>
			<TimelineItem status="complete">
				<TimelineMarker variant="icon">
					<CheckIcon aria-hidden />
				</TimelineMarker>
				<TimelineConnector />
				<TimelineTitle>Design approved</TimelineTitle>
				<TimelineTime dateTime="2026-11-09">9 Nov</TimelineTime>
			</TimelineItem>
			<TimelineItem status="current">
				<TimelineMarker variant="icon">
					<Clock3Icon aria-hidden />
				</TimelineMarker>
				<TimelineConnector edge="dashed" />
				<TimelineTitle>Testing in progress</TimelineTitle>
				<TimelineTime dateTime="2026-11-10">10 Nov</TimelineTime>
				<TimelineDescription>
					Checking the new sign-in flow with the support team.
				</TimelineDescription>
			</TimelineItem>
			<TimelineItem status="upcoming">
				<TimelineMarker variant="icon">
					<CalendarDaysIcon aria-hidden />
				</TimelineMarker>
				<TimelineConnector />
				<TimelineTitle>Release planned</TimelineTitle>
				<TimelineTime dateTime="2026-11-12">12 Nov</TimelineTime>
			</TimelineItem>
		</Timeline>
	),
	play: async ({ canvas, userEvent }) => {
		const [past, current, upcoming] = canvas.getAllByRole("listitem");
		await userEvent.tab();
		await expect(current).toHaveFocus();
		await expect(current).toHaveAttribute("aria-current", "step");
		await userEvent.keyboard("{ArrowDown}");
		await expect(upcoming).toHaveFocus();
		await userEvent.keyboard("{Home}");
		await expect(past).toHaveFocus();
	},
});

/** A dashed tail tells the reader there are earlier events below. */
export const DashedConnector = meta.story({
	render: (args) => (
		<Timeline {...args}>
			<TimelineItem>
				<TimelineMarker />
				<TimelineConnector edge="dashed" />
				<TimelineTitle>Pull request merged</TimelineTitle>
				<TimelineTime dateTime="2026-11-10T14:32">10 Nov, 2:32 pm</TimelineTime>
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

/** Feed mode keeps each article reachable while older entries load. */
export const LoadingFeed = meta.story({
	args: { feed: true, busy: true },
	render: (args) => (
		<>
			<Timeline {...args}>
				<Events />
			</Timeline>
			<p role="status" className="mt-4 ps-10 text-sm text-muted-foreground">
				Loading earlier events…
			</p>
		</>
	),
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Loading earlier events");
		const feed = canvas.getByRole("feed", { name: "Activity", busy: true });
		const articles = within(feed).getAllByRole("article");
		await expect(articles).toHaveLength(3);
		await userEvent.tab();
		await userEvent.keyboard("{PageDown}");
		await expect(articles[1]).toHaveFocus();
		await expect(articles[1]).toHaveAttribute("aria-posinset", "2");
		await userEvent.keyboard("{PageUp}");
		await expect(articles[0]).toHaveFocus();
	},
});
