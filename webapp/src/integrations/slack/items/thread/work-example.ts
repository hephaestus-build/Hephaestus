import type { GetWorkItemResponse, WorkDiscussion } from "@/api/types.gen";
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

function message(minutes: number, author: { id: string }, text: string, reply = true) {
	return {
		ts: stamp(minutes),
		sentAt: minutesBefore(minutes),
		url: address(minutes),
		reply,
		edited: false,
		author: author.id,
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

const discussion: WorkDiscussion = {
	threadTs: stamp(190),
	partial: false,
	messages: [
		{
			...message(
				190,
				maya,
				"Should the route keep a stop that closed for the winter? Riders who saved Larch Pass still see it on their map, and the directions send them to a locked gate.",
				false,
			),
			details: { observedAt: minutesBefore(3), reactions: { eyes: 3 }, files: [] },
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
			details: {
				observedAt: minutesBefore(3),
				reactions: { "+1": 2, tada: 1 },
				files: [{ type: "png", bytes: 184_320 }],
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
export const threadWork = {
	asOf: minutesBefore(2),
	item: {
		id: "7301",
		kind: "chat.thread",
		lastActivityAt: minutesBefore(41),
		lastActivityKind: "REPLIED",
		reference: exampleReference({
			...origin,
			kind: "chat.thread",
			id: "7301",
			itemId: "7301",
			title: "Should the route keep a stop that closed for the winter?",
			path: "#route-planning",
			url: address(190),
			place: channel,
		}),
	},
	discussion,
	history: [
		{ kind: "CREATED", occurredAt: minutesBefore(190), actor: maya, url: address(190) },
		{ kind: "REPLIED", occurredAt: minutesBefore(172), actor: jonas, url: address(172) },
		{ kind: "REPLIED", occurredAt: minutesBefore(151), actor: priya, url: address(151) },
		{ kind: "REPLIED", occurredAt: minutesBefore(64), actor: maya, url: address(64) },
		{ kind: "REPLIED", occurredAt: minutesBefore(41), actor: jonas, url: address(41) },
	],
	relations: [],
} satisfies GetWorkItemResponse;

/** The people that the route passes to the messages. */
export const threadPeople = [maya, jonas, priya];
