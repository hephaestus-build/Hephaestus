import type { StoryContext } from "@storybook/react-vite";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import {
	figma,
	github,
	gitlab,
	outline,
	slack,
	wordsFor,
} from "@/stories/integrations/context-examples";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore, hoursBefore } from "@/stories/story-clock";
import { ItemEvents } from "./ItemEvents";

const meta = preview.meta({
	component: ItemEvents,
	parameters: { layout: "padded" },
	args: { here: github.here, events: github.events, wordsFor },
});

function eventsOf(canvas: StoryContext["canvas"]) {
	return within(canvas.getByRole("list", { name: "Work history" }))
		.getAllByRole("listitem")
		.map((row) => row.textContent);
}

/** A pull request. A change of status in a Project and a force-push are events of GitHub alone. */
export const GitHub = meta.story({
	play: async ({ canvas }) => {
		const events = eventsOf(canvas);
		await expect(events).toHaveLength(8);
		await expect(events[0]).toMatch(/^Reviewed.*Dune Lark.*State: Approved/u);
		await expect(events[1]).toMatch(/^Status changed.*Status: In progress.*In review/u);
		await expect(events[3]).toMatch(/^Review requested.*Moss Pier.*Reviewer: .*Dune Lark/u);
		await expect(events[2]).toMatch(/^Force-pushed/u);
		await expect(events[7]).toMatch(/^Opened.*Moss Pier/u);
	},
});

/** An issue. Label, milestone, iteration and weight each have an event of their own in GitLab. */
export const GitLab = meta.story({
	args: { here: gitlab.here, events: gitlab.events },
	play: async ({ canvas }) => {
		const events = eventsOf(canvas);
		await expect(events[0]).toMatch(/^Weight changed.*Weight: 2.*3$/u);
		await expect(events[3]).toMatch(/^Label added.*Label: workflow::in dev$/u);
	},
});

/** A thread. Slack does not say that a thread went quiet: that event has no person. */
export const Slack = meta.story({
	args: { here: slack.here, events: slack.events },
	play: async ({ canvas }) => {
		const events = eventsOf(canvas);
		await expect(events[0]).toMatch(/^Nobody wrote for a while/u);
		await expect(events[0]).not.toMatch(/·/u);
		await expect(events[2]).toMatch(/^Also sent to the channel.*Teo Bell/u);
		await expect(events[5]).toMatch(/^Posted first message.*Iza Mora/u);
	},
});

/** A document. A move names both collections. */
export const Outline = meta.story({
	args: { here: outline.here, events: outline.events },
	play: async ({ canvas }) => {
		const events = eventsOf(canvas);
		await expect(events[0]).toMatch(/^Edited.*Ben Harrow/u);
		await expect(events[4]).toMatch(/^Moved.*Collection: .*Drafts.*changed to.*Field notes/u);
		await expect(events[5]).toMatch(/^Published/u);
	},
});

/** A design file. A comment is a part of the file, and the row says so. */
export const Figma = meta.story({
	args: { here: figma.here, events: figma.events },
	play: async ({ canvas }) => {
		const events = eventsOf(canvas);
		await expect(events[0]).toMatch(/^Version saved.*Name: Saved stops v3/u);
		await expect(events[1]).toMatch(
			/^Dev status changed.*Layer: Stop card.*Status: Ready for dev/u,
		);
		await expect(events[3]).toMatch(/^Commented.*Omar Vance.*in a comment.*Layer: Stop card$/u);
	},
});

/** Events of several pieces of work, as "what did I miss" asks for. Each names its work. */
export const AcrossWork = meta.story({
	args: {
		here: undefined,
		events: [
			...github.events.slice(0, 1),
			...slack.events.slice(2, 3),
			...outline.events.slice(0, 1),
			...figma.events.slice(1, 2),
		],
	},
	play: async ({ canvas }) => {
		const events = eventsOf(canvas);
		await expect(events[0]).toMatch(/Save the last stop/u);
		await expect(events[1]).toMatch(/^Also sent to the channel.*Where did the stops go\?/u);
		await expect(events[2]).toMatch(/^Edited.*Crossing the river/u);
		await expect(events[3]).toMatch(/^Dev status changed.*Trail app/u);
	},
});

/** One event changed two fields. Each change names its field, the old value and the new one. */
export const TwoChanges = meta.story({
	args: { events: github.events.slice(1, 2) },
	play: async ({ canvas }) => {
		const [event] = eventsOf(canvas);
		await expect(event).toMatch(
			/Status: In progress.*changed to.*In review.*Iteration: Sprint 11.*changed to.*Sprint 12$/u,
		);
	},
});

/** A removed value has no new side. The row says what the value was. */
export const ValueRemoved = meta.story({
	args: {
		events: github.events.slice(4, 5).map((event) => ({
			...event,
			type: "github.unlabeled",
			changes: [{ field: "label", old: { text: "bug" } }],
		})),
	},
	play: async ({ canvas }) => {
		await expect(eventsOf(canvas)[0]).toMatch(/^Label removed.*Label: was bug$/u);
	},
});

/**
 * A description is too long to keep in an event. The row says that it changed and shows no text.
 * A value that was removed and is too long says that it was removed.
 */
export const ValueLeftOut = meta.story({
	args: {
		events: github.events.slice(7, 8).map((event) => ({
			...event,
			type: "edited",
			changes: [
				{ field: "title", old: { text: "Save the stop" }, new: { text: "Save the last stop" } },
				{ field: "description", old: { omitted: "too_long" }, new: { omitted: "too_long" } },
				{ field: "note", old: { omitted: "too_long" } },
			],
		})),
	},
	play: async ({ canvas }) => {
		await expect(eventsOf(canvas)[0]).toMatch(
			/^Edited.*Title: Save the stop.*Save the last stop.*Description: changed, too long to showNote: removed, too long to show$/u,
		);
	},
});

/**
 * Hephaestus found the change at a read and the tool gave no time. The row names both reads.
 * Two exact times are long: they stand under the title, also in a column of medium width.
 */
export const BetweenTwoReads = meta.story({
	decorators: [
		(Story) => (
			<div className="w-104 max-w-full">
				<Story />
			</div>
		),
	],
	args: {
		events: github.events.slice(4, 5).map((event) => ({
			...event,
			time: { after: hoursBefore(30), before: hoursBefore(6) },
		})),
	},
	play: async ({ canvas }) => {
		const row = within(canvas.getByRole("list", { name: "Work history" })).getByRole("listitem");
		await expect(row).toHaveTextContent(/between .+ and .+/u);
		await expect(row.querySelectorAll("time")).toHaveLength(2);
		await expect(row).not.toHaveTextContent(/ago/u);
		const title = within(row).getByText(/^Label added/u);
		await expect(title.getBoundingClientRect().width).toBeGreaterThan(
			row.getBoundingClientRect().width / 2,
		);
	},
});

/** The list never says that it is complete. It says since when Hephaestus has followed the work. */
export const FollowedSince = meta.story({
	args: { events: github.events.slice(0, 3), coverage: { followedSince: daysBefore(40) } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^Hephaestus has followed this since \d+ \w+ \d{4}\.$/u),
		).toBeVisible();
		await expect(canvas.queryByText(/complete/iu)).toBeNull();
	},
});

/** Hephaestus did not follow the work for a time. The list names the gap, and a gap that is still open. */
export const FollowedSinceWithGaps = meta.story({
	args: {
		events: github.events.slice(0, 3),
		coverage: {
			followedSince: daysBefore(40),
			gaps: [{ from: daysBefore(20), until: daysBefore(18) }, { from: daysBefore(2) }],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				/^Hephaestus has followed this since .+\. Hephaestus did not follow this from .+ to .+\. Hephaestus stopped following this on .+\.$/u,
			),
		).toBeVisible();
	},
});

/** Hephaestus lost the connection for some hours of one day. The sentence names the day once. */
export const FollowedSinceWithAShortGap = meta.story({
	args: {
		events: github.events.slice(0, 3),
		coverage: {
			followedSince: daysBefore(40),
			gaps: [{ from: daysBefore(20), until: daysBefore(20) }],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				/^Hephaestus has followed this since .+\. Hephaestus did not follow this for a time on [^.]+\.$/u,
			),
		).toBeVisible();
	},
});

/** A type that this build does not know keeps its own name, in words, and a neutral icon. */
export const UnknownType = meta.story({
	args: {
		events: github.events
			.slice(0, 1)
			.map((event) => ({ ...event, type: "github.merge_queue.entry_added" })),
	},
	play: async ({ canvas }) => {
		await expect(eventsOf(canvas)[0]).toMatch(/^Merge queue entry added · .*Dune Lark/u);
	},
});

/**
 * The reader cannot see who did it, or what a field names now. The event stays.
 * It names no person, and the field says that its value is not available.
 */
export const NotAvailable = meta.story({
	args: {
		events: github.events.slice(3, 4).map((event) => ({
			...event,
			actor: { availability: "UNAVAILABLE" as const },
			changes: [
				{ field: "reviewer", new: { reference: { availability: "UNAVAILABLE" as const } } },
			],
		})),
	},
	play: async ({ canvas }) => {
		const events = eventsOf(canvas);
		await expect(events).toHaveLength(1);
		await expect(events[0]).toMatch(/^Review requested.*Reviewer: not available$/u);
		await expect(events[0]).not.toMatch(/·|Work unavailable/u);
	},
});

/** Hephaestus follows the work and has no event of it yet. The sentence stands alone. */
export const FollowedSinceAndNothingYet = meta.story({
	args: { events: [], coverage: { followedSince: daysBefore(3) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Hephaestus has followed this since .+\.$/u)).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const Missing = meta.story({
	args: { events: [], missing: "INCOMPLETE" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus has not read all of this yet.")).toBeVisible();
		await expect(canvas.queryByRole("list")).toBeNull();
	},
});

export const Empty = meta.story({
	args: { events: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).toBeNull();
		await expect(canvas.queryByRole("paragraph")).toBeNull();
	},
});

export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(eventsOf(canvas)).toHaveLength(8);
		await expectNoPageOverflow();
	},
});
