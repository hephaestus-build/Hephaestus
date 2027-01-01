import type { SlackMessage, SlackThread, SlackThreadPage, VisibleReference } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { minutesBefore } from "@/stories/story-clock";

const origin = { provider: "SLACK", sourceKey: "SLACK/trailhead" };
const person = (id: string, title: string) =>
	exampleReference({ ...origin, kind: "person", id, title });
const maya = person("U07MAYA", "Maya Okafor");
const jonas = person("U07JONAS", "Jonas Weber");
const priya = person("U07PRIYA", "Priya Nair");

const stamp = (minutes: number) => (minutesBefore(minutes).getTime() / 1000).toFixed(6);
const address = (minutes: number) =>
	`https://trailhead.slack.com/archives/C07ROUTES/p${stamp(minutes).replace(".", "")}`;

function message(
	minutes: number,
	author: VisibleReference,
	text: string,
	reply = true,
): SlackMessage {
	return {
		id: stamp(minutes),
		sentAt: minutesBefore(minutes),
		url: address(minutes),
		reply,
		edited: false,
		author,
		text,
	};
}

const channel = exampleReference({
	...origin,
	kind: "chat.channel",
	id: "C07ROUTES",
	title: "route-planning",
	nativeLabel: "#route-planning",
	url: "https://trailhead.slack.com/archives/C07ROUTES",
	traits: [{ code: "PUBLIC", name: "Public" }],
});

export const threadStarted = minutesBefore(190);

const thread: SlackThread = {
	channelId: "routes",
	incomplete: false,
	messages: [
		{
			...message(
				190,
				maya,
				"Should the route keep a stop that closed for the winter? Riders who saved Larch Pass still see it on their map, and the directions send them to a locked gate.",
				false,
			),
			extras: { observedAt: minutesBefore(3), reactions: { eyes: 3 }, files: [] },
		},
		message(
			172,
			jonas,
			"I would keep the stop and mark it closed. If we remove it, the saved route changes shape and nobody knows why.",
		),
		{
			...message(
				151,
				priya,
				"Agreed. I drew the closed state with the reopening date under the name. The screenshot shows it on a phone.",
			),
			edited: true,
			extras: {
				observedAt: minutesBefore(3),
				reactions: { "+1": 2, tada: 1 },
				files: [{ type: "png", bytes: 184_320, name: "closed-stop.png" }],
			},
		},
		message(
			64,
			maya,
			"That works. Can the directions skip a closed stop and say so in the first step?",
		),
		message(
			41,
			jonas,
			"Yes. I will add the skip and a line that names the closed stop. I will post the change here when it is ready for review.",
		),
	],
};

/** A complete thread: every message, each author named, with reactions and one file. */
export const threadPage: SlackThreadPage = {
	work: {
		asOf: minutesBefore(2),
		item: {
			id: "7301",
			kind: "slack.thread",
			lastActivityAt: minutesBefore(41),
			lastActivityKind: "REPLIED",
			reference: exampleReference({
				...origin,
				kind: "slack.thread",
				id: "7301",
				itemId: "7301",
				title: "Should the route keep a stop that closed for the winter?",
				path: "#route-planning",
				url: address(190),
				place: channel,
			}),
		},
		relations: [],
	},
	thread,
};

/** Replies between the first message and the newest ones, as the page before them holds them. */
export const earlierReplies = [
	message(185, priya, "Three riders wrote to us about Larch Pass this week."),
	message(180, maya, "I added their messages to the interview notes."),
];

/** A long thread: its first message, its newest replies, and older ones that wait between them. */
export const longThread: SlackThread = {
	...thread,
	messages: [...thread.messages.slice(0, 1), ...thread.messages.slice(-2)],
	earlier: stamp(64),
};
