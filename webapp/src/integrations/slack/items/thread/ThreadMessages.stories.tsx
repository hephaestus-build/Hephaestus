import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemArrival } from "@/integrations/items/ArrivalTarget";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { ThreadMessages } from "./ThreadMessages";
import { threadPeople, threadStarted, threadWork } from "./work-example";

const sentAt = minutesBefore(35);
const ts = (sentAt.getTime() / 1000).toFixed(6);
const message = {
	ts,
	sentAt,
	reply: false,
	edited: false,
	author: "Kim",
	text: "Which stop should we keep when the route changes?",
};
const discussion = { threadTs: ts, partial: false, messages: [message] };
const meta = preview.meta({
	component: ThreadMessages,
	args: { discussion },
});

/** Every message of the thread. Each one has a face, a name, and how long ago it was sent. */
export const Complete = meta.story({
	args: { discussion: threadWork.discussion, actors: threadPeople },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Maya Okafor")).toHaveLength(2);
		await expect(canvas.getAllByText("Jonas Weber")).toHaveLength(2);
		await expect(canvas.getByText("Priya Nair")).toBeVisible();
		await expect(canvas.queryByText("Unknown account")).toBeNull();
		await expect(canvas.queryByText("This is part of the thread.")).toBeNull();
		await expect(canvas.queryByText(/As of/u)).toBeNull();
		const [sent] = canvas.getAllByText("about 3 hours ago");
		await expect(sent).toHaveAttribute("datetime", threadStarted.toISOString());
		// The exact time is on hover, to the minute.
		await expect(sent?.title).toMatch(/^\d{1,2} \w+ \d{4}, \d{1,2}:\d{2} [ap]m$/u);
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Thread messages" })).toContainElement(
			canvas.getByText(message.text),
		);
		await expect(canvas.getByText("35 minutes ago")).toBeVisible();
		await expect(canvas.queryByText("Reply")).toBeNull();
		await expect(canvas.queryByText("This is part of the thread.")).toBeNull();
		await expect(canvas.queryByText("Attachment")).toBeNull();
	},
});

export const MissingProfile = meta.story({
	args: { discussion: { ...discussion, messages: [{ ...message, author: "USAM" }] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unknown account")).toBeVisible();
		await expect(canvas.queryByText("USAM")).toBeNull();
		// A neutral face, never initials made from the fallback words.
		await expect(canvas.queryByText("UA")).toBeNull();
	},
});

export const Partial = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		discussion: {
			...discussion,
			partial: true,
			messages: [
				{
					...message,
					sentAt: minutesBefore(20),
					ts: (minutesBefore(20).getTime() / 1000).toFixed(6),
					author: "Ali",
					text: "Keep the stop the rider chose.",
					reply: true,
					edited: true,
					details: {
						observedAt: minutesBefore(4),
						reactions: { ready_for_a_second_look: 3 },
						files: [{ type: "png", bytes: 120 }],
					},
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This is part of the thread.")).toBeVisible();
		await expect(canvas.getByText(/\(edited\)/iu)).toBeVisible();
		await expect(canvas.getByRole("img", { name: "ready_for_a_second_look" })).toBeVisible();
		await expect(canvas.queryByRole("img", { name: "Add reaction" })).toBeNull();
		await expect(canvas.getByText("120 bytes · png")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const KnownProfile = meta.story({
	args: {
		discussion: { ...discussion, messages: [{ ...message, author: "USAM" }] },
		actors: [
			exampleReference({ provider: "SLACK", kind: "person", id: "USAM", title: "Sam Rivera" }),
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Sam Rivera")).toBeVisible();
		await expect(canvas.queryByText("USAM")).toBeNull();
	},
});

export const LinkedReply = meta.story({
	args: {
		discussion: {
			...discussion,
			messages: [
				{
					...message,
					author: "USAM",
					authorName: "Sam Rivera",
					url: "https://trail.slack.com/archives/CRIDE/p1793373500123456",
					details: { observedAt: sentAt, reactions: { eyes: 2 }, files: [] },
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Sam Rivera")).toBeVisible();
		await expect(canvas.getByText("SR")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /35 minutes ago/u })).toHaveAttribute(
			"href",
			"https://trail.slack.com/archives/CRIDE/p1793373500123456",
		);
		await expect(canvas.getByRole("img", { name: "eyes" })).toHaveTextContent("👀");
	},
});

/** A link to one message arrives at that message, and at no other. */
export const ArrivesAtMessage = meta.story({
	args: { discussion: threadWork.discussion, actors: threadPeople },
	render: (args) => (
		<ItemArrival value={{ part: "MESSAGE", id: threadWork.discussion.messages[2]?.ts ?? "" }}>
			<ThreadMessages {...args} />
		</ItemArrival>
	),
	play: async ({ canvas }) => {
		const arrived = canvas.getByText(/I drew the closed state/u).closest(".relative");
		await expect(arrived).not.toBeNull();
		await expect(arrived).not.toContainElement(canvas.getByText(/I would keep the stop/u));
		await expect(canvas.getByText(/I would keep the stop/u).closest(".relative")).toBeNull();
	},
});
