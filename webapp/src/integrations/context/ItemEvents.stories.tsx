import type { StoryContext } from "@storybook/react-vite";
import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";
import { figma, github, gitlab, outline, slack, wordsFor } from "./fixtures";
import { ItemEvents } from "./ItemEvents";

const meta = preview.meta({
	component: ItemEvents,
	parameters: { layout: "padded" },
	args: { here: github.here, events: github.events, wordsFor },
});

function eventsOf(canvas: StoryContext["canvas"]) {
	return within(canvas.getByRole("list", { name: "History" }))
		.getAllByRole("listitem")
		.map((row) => row.textContent);
}

/** A pull request. A change of status in a Project and a force-push are events of GitHub alone. */
export const GitHub = meta.story({
	play: async ({ canvas }) => {
		const events = eventsOf(canvas);
		await expect(events).toHaveLength(8);
		await expect(events[0]).toMatch(/^Reviewed.*Dune Lark.*State: Approved/u);
		await expect(events[1]).toMatch(/^Status changed.*From: In progress.*To: In review/u);
		await expect(events[2]).toMatch(/^Force-pushed/u);
		await expect(events[7]).toMatch(/^Opened.*Moss Pier/u);
	},
});

/** An issue. Label, milestone, iteration and weight each have an event of their own in GitLab. */
export const GitLab = meta.story({
	args: { here: gitlab.here, events: gitlab.events },
	play: async ({ canvas }) => {
		const events = eventsOf(canvas);
		await expect(events[0]).toMatch(/^Weight changed.*From: 2.*To: 3/u);
		await expect(events[3]).toMatch(/^Label added.*workflow::in dev/u);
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
		await expect(events[4]).toMatch(/^Moved.*From: Drafts.*To: Field notes/u);
		await expect(events[5]).toMatch(/^Published/u);
	},
});

/** A design file. A comment is a part of the file, and the row says so. */
export const Figma = meta.story({
	args: { here: figma.here, events: figma.events },
	play: async ({ canvas }) => {
		const events = eventsOf(canvas);
		await expect(events[0]).toMatch(/^Version saved.*Name: Saved stops v3/u);
		await expect(events[1]).toMatch(/^Dev status changed.*Status: Ready for dev/u);
		await expect(events[3]).toMatch(/^Commented.*Omar Vance.*comment.*Layer: Stop card/u);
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

/** The list starts later than the work. It says from when it is complete. */
export const CompleteSince = meta.story({
	args: { events: github.events.slice(0, 3), completeSince: daysBefore(0.2) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^Complete since .*Earlier events are not in this list\.$/u),
		).toBeVisible();
	},
});

/** A type that this build does not know keeps its own name and a neutral icon. */
export const UnknownType = meta.story({
	args: { events: github.events.slice(0, 1).map((event) => ({ ...event, type: "github.pinned" })) },
	play: async ({ canvas }) => {
		await expect(eventsOf(canvas)[0]).toMatch(/^Pinned.*Dune Lark/u);
	},
});

export const Missing = meta.story({
	args: { events: [], missing: "incomplete" },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This is not read to the end yet.")).toBeVisible();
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
