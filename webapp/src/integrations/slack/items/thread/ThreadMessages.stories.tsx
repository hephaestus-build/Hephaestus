import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import type { SlackMessage } from "@/api/types.gen";
import { ItemArrival } from "@/integrations/items/ArrivalTarget";
import { exampleReference } from "@/stories/integrations/test-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";
import { ThreadMessages } from "./ThreadMessages";
import { earlierReplies, threadPage, threadStarted } from "./work-fixtures";

const sentAt = minutesBefore(35);
const message: SlackMessage = {
	id: (sentAt.getTime() / 1000).toFixed(6),
	sentAt,
	reply: false,
	edited: false,
	author: exampleReference({
		provider: "SLACK",
		kind: "person",
		id: "USAM",
		title: "Sam Rivera",
	}),
	text: "Which stop should we keep when the route changes?",
};
const whole = { incomplete: false, hasEarlier: false };
const { messages } = threadPage.thread;
const paging = { hasMore: true, isLoadingMore: false, onLoadMore: fn() };

const meta = preview.meta({
	component: ThreadMessages,
	args: { thread: { ...whole, messages: [message] } },
});

/** Every message of the thread. Each one has a face, a name, and how long ago it was sent. */
export const Complete = meta.story({
	args: { thread: { ...whole, messages } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Maya Okafor")).toHaveLength(2);
		await expect(canvas.getAllByText("Jonas Weber")).toHaveLength(2);
		await expect(canvas.getByText("Priya Nair")).toBeVisible();
		await expect(canvas.queryByText("Unknown account")).toBeNull();
		await expect(canvas.queryByText(/Partial thread/u)).toBeNull();
		await expect(canvas.getByText("closed-stop.png")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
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
		await expect(canvas.queryByText("Attachment")).toBeNull();
	},
});

/** Hephaestus does not show this person by name. */
export const MissingProfile = meta.story({
	args: { thread: { ...whole, messages: [{ ...message, author: undefined }] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Unknown account")).toBeVisible();
		// A neutral face, never initials made from the fallback words.
		await expect(canvas.queryByText("UA")).toBeNull();
	},
});

/** Slack has messages of this thread that Hephaestus does not have. */
export const Partial = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		thread: {
			incomplete: true,
			hasEarlier: false,
			messages: [
				{
					...message,
					text: "Keep the stop the rider chose.",
					reply: true,
					edited: true,
					extras: {
						observedAt: minutesBefore(4),
						reactions: { ready_for_a_second_look: 3 },
						files: [{ type: "png", bytes: 120 }],
					},
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Partial thread · 1 message shown")).toBeVisible();
		await expect(canvas.getByText(/\(edited\)/iu)).toBeVisible();
		await expect(canvas.getByRole("img", { name: "ready_for_a_second_look" })).toBeVisible();
		await expect(canvas.queryByRole("img", { name: "Add reaction" })).toBeNull();
		await expect(canvas.getByText("120 bytes · png")).toBeVisible();
		await expectNoPageOverflow();
	},
});

/** A long thread keeps its first message in place. The older replies load under it. */
export const EarlierReplies = meta.story({
	args: {
		thread: {
			incomplete: false,
			hasEarlier: true,
			messages: [...messages.slice(0, 1), ...messages.slice(-2)],
		},
		earlier: { ...paging, replies: [] },
	},
	play: async ({ canvas, userEvent }) => {
		const more = canvas.getByRole("button", { name: "Show earlier replies" });
		await expect(canvas.getByText(/Riders who saved Larch Pass/u)).toAppearBefore(more);
		await expect(more).toAppearBefore(canvas.getByText(/Can the directions skip/u));
		// Part of a thread claims no count.
		await expect(canvas.queryByText(/\d replies/u)).toBeNull();
		await userEvent.click(more);
		await expect(paging.onLoadMore).toHaveBeenCalled();
	},
});

/** The older replies did not load. The rest of the thread stays. */
export const EarlierRepliesFailed = meta.story({
	args: {
		thread: { incomplete: false, hasEarlier: true, messages },
		earlier: { ...paging, replies: [], loadMoreError: new Error("Failed") },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("We could not load earlier replies")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Retry" })).toBeVisible();
	},
});

/** All older replies are here, so the count of the whole thread is known. */
export const EarlierRepliesLoaded = meta.story({
	args: {
		thread: {
			...whole,
			messages: [...messages.slice(0, 1), ...earlierReplies, ...messages.slice(1)],
		},
		earlier: { ...paging, hasMore: false, replies: earlierReplies },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("6 replies")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const LinkedReply = meta.story({
	args: {
		thread: {
			...whole,
			messages: [
				{
					...message,
					url: "https://trail.slack.com/archives/CRIDE/p1793373500123456",
					extras: { observedAt: sentAt, reactions: { eyes: 2 }, files: [] },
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
	args: { thread: { ...whole, messages } },
	render: (args) => (
		<ItemArrival value={{ part: "MESSAGE", id: messages[2]?.id ?? "" }}>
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
