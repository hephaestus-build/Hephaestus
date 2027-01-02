import type { SlackChannel, SlackInsights, SlackThreadRow } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore, minutesBefore, STORY_NOW } from "@/stories/story-clock";

const origin = { provider: "SLACK", sourceKey: "SLACK/trailhead" };
const person = (id: string, title: string) =>
	exampleReference({ ...origin, kind: "person", id, title });
const maya = person("maya", "Maya Okafor");
const jonas = person("jonas", "Jonas Weber");
const priya = person("priya", "Priya Nair");
const lin = person("lin", "Lin Shah");
const eli = person("eli", "Eli West");

function place(id: string, name: string) {
	return exampleReference({
		...origin,
		kind: "chat.channel",
		id,
		title: name,
		nativeLabel: `#${name}`,
	});
}
const routes = place("routes", "route-planning");
const releases = place("releases", "releases");

function thread(
	id: string,
	title: string,
	channel: typeof routes,
	facts: Omit<SlackThreadRow, "id" | "reference" | "channelId">,
): SlackThreadRow {
	return {
		...facts,
		id,
		channelId: channel.id,
		reference: exampleReference({
			...origin,
			kind: "slack.thread",
			id,
			itemId: id,
			title,
			place: channel,
		}),
	};
}

export const threads: SlackThreadRow[] = [
	thread("71", "Should the route keep a stop that closed for the winter?", routes, {
		author: maya,
		startedAt: minutesBefore(190),
		replies: 4,
		participants: [maya, jonas, priya, lin, eli],
		lastMessageAt: minutesBefore(41),
		lastReplyBy: jonas,
		answered: true,
	}),
	thread("72", "Who can check the release notes before Thursday?", releases, {
		author: priya,
		startedAt: hoursBefore(20),
		replies: 0,
		participants: [priya],
		lastMessageAt: hoursBefore(20),
		answered: false,
	}),
	// A reply can exist in Slack that is not here, and nobody of it is shown by name.
	thread("73", "The map is slow on an old phone", routes, {
		startedAt: daysBefore(6),
		replies: 0,
		participants: [],
		lastMessageAt: daysBefore(6),
	}),
];

/** A thread whose words, channel and people are as long as Slack allows people to write them. */
export const longThreadRow: SlackThreadRow = thread(
	"long",
	"Which entrance should the directions name at East Quay while the footbridge and the riverside path are closed for repairs, and who tells the riders who saved the old one",
	place("long", "field-notes-of-the-routes-along-the-river-and-the-harbour-in-the-winter-season"),
	{
		author: person("max", "Maximiliane Alexandrovna Featherstonehaugh-Cholmondeley"),
		startedAt: daysBefore(12),
		replies: 1240,
		participants: [
			person("max", "Maximiliane Alexandrovna Featherstonehaugh-Cholmondeley"),
			maya,
			jonas,
		],
		lastMessageAt: hoursBefore(2),
		lastReplyBy: maya,
		answered: true,
	},
);

export const manyThreads: SlackThreadRow[] = Array.from({ length: 60 }, (_, index) =>
	thread(`many-${index + 1}`, `Question ${index + 1} about the route`, routes, {
		author: index % 2 === 0 ? maya : jonas,
		startedAt: daysBefore(index + 1),
		replies: index % 7,
		participants: [maya, jonas],
		lastMessageAt: daysBefore(index),
		lastReplyBy: priya,
		answered: index % 7 > 0,
	}),
);

export const channels: SlackChannel[] = [
	{ id: releases.id, name: "releases", private: true, complete: true },
	{ id: routes.id, name: "route-planning", private: false, complete: true },
];

export const insights: SlackInsights = {
	asOf: new Date(STORY_NOW),
	complete: true,
	threads: { count: 26, query: "" },
	unanswered: { count: 5, query: "answered=false" },
	messages: 148,
	channels: [
		{
			channelId: releases.id,
			threads: { count: 8, query: "channel=releases" },
			unanswered: { count: 5, query: "answered=false&channel=releases" },
			messages: 31,
			lastMessageAt: hoursBefore(20),
		},
		{
			channelId: routes.id,
			threads: { count: 18, query: "channel=routes" },
			unanswered: { count: 0, query: "answered=false&channel=routes" },
			messages: 117,
			lastMessageAt: minutesBefore(41),
		},
	],
};
