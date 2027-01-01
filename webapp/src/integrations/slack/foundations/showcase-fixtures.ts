import type { QueryFilter } from "@/integrations/slack/components/Modifier";
import type { HuddleRecord } from "@/integrations/slack/examples/HuddleRow";
import type { TaskCard } from "@/integrations/slack/examples/Plan";
import type { Report } from "@/integrations/slack/examples/RouteReport";
import type { Result } from "@/integrations/slack/examples/SearchResults";
import type { SplitConversation } from "@/integrations/slack/examples/SplitView";
import {
	app,
	broadcast,
	clip,
	discussion,
	iza,
	nori,
	maps,
	report,
	root,
	teo,
	recordingEntry,
	pinnedReply,
} from "@/integrations/slack/foundations/fixtures";
import type { ChannelDetails } from "@/integrations/slack/items/thread/ChannelHeader";
import type { Entry } from "@/integrations/slack/items/thread/Conversation";
import type { ListLine } from "@/integrations/slack/items/thread/RichList";
import type { Reading } from "@/integrations/slack/items/thread/Table";
import { inStoryYear } from "@/stories/story-clock";

export const members = { people: [iza, teo, nori], count: 14 };
export const threadDate = inStoryYear("06-09T09:00");
export const conversation = {
	channel: { ...maps, topic: "Route updates and access at each stop" },
	tabs: ["Files & links", "Bookmarks", { canvas: "Saved stops" }],
	members,
	day: "June 9th",
	joined: { name: nori.name, time: "8:50 AM" },
	root,
	followUp: broadcast,
	thread: discussion,
} satisfies SplitConversation;
export const selectedReport = {
	kind: "message",
	id: "opening",
	message: { ...root, selectedThread: true },
} satisfies Entry;
export const desktop = {
	channel: maps,
	members,
	tabs: ["Files & links", "Pins"] satisfies ChannelDetails["tabs"],
	thread: discussion,
	entries: [
		{ kind: "day", id: "day", label: conversation.day },
		selectedReport,
		recordingEntry,
		{ kind: "unread", id: "unread" },
		pinnedReply,
	] satisfies Entry[],
};
export const matches = [
	{ ...iza, title: "Route planning" },
	{ name: "Iza Mora", title: "Service design", photo: nori.photo },
];
export const meetings = [
	{
		title: "Reload the river route",
		channel: "maps",
		members: { people: [iza, nori, teo] },
		time: "9:07 AM",
		duration: "7 min",
	},
	{
		title: "Step-free stops",
		channel: "river-routes",
		members: { people: [iza, nori] },
		time: "Yesterday",
		duration: "12 min",
		missed: true,
	},
	{
		title: "Marker colors",
		channel: "maps",
		members: { people: [nori, teo] },
		time: "Monday",
		duration: "4 min",
	},
] satisfies [HuddleRecord, HuddleRecord, HuddleRecord];
export const filters = [
	{ field: "in", value: "#maps" },
	{ field: "from", value: "@Iza Mora" },
] satisfies [QueryFilter, QueryFilter];
export const results = [
	{
		channel: maps,
		message: {
			...report,
			text: [
				"Did anyone else lose their ",
				{ kind: "highlight", text: "saved stops" },
				" after a reload?",
			],
		},
		day: "June 9th",
	},
	{
		channel: maps,
		message: {
			...report,
			time: "3:15 PM",
			state: "sent",
			text: [
				"We kept the ",
				{ kind: "highlight", text: "saved stops" },
				" on the last train route.",
			],
		},
		day: "June 8th",
	},
] satisfies Result[];
export const form = {
	message: {
		author: app,
		state: "sent",
		time: "9:04 AM",
		text: [{ kind: "bold", text: "Four missing stops" }],
	},
	summary: "The map opens with an empty list.",
	fields: [
		{ label: "Route", value: "River route" },
		{ label: "Reported by", value: [{ kind: "mention", text: "@Iza Mora" }] },
		{ label: "Connection", value: "Offline" },
		{ label: "Stops", value: "4" },
	],
	steps: ["Save Quarry, Mill, Pier and Ridge.", "Go offline and reload the map."],
	from: iza,
	picture: { src: clip.poster, alt: clip.description },
} satisfies Report;
export const checkRun = [
	{ title: "Load the saved stops", status: "complete", output: "4 stops" },
	{ title: "Compare the stop order", status: "complete", output: "All stops match." },
	{ title: "Reload offline", status: "in_progress", details: "Waiting for the map to open" },
] satisfies TaskCard[];
export const rows = ["Quarry", "Mill", "Pier", "Ridge"].map((stop, i) => ({
	stop,
	before: i + 1,
	after: i + 1,
})) satisfies Reading[];
export const steps = [
	{ text: "Save the river route.", children: ["Quarry and Mill", "Pier and Ridge"] },
	{ text: ["Ask ", { kind: "mention", text: "@Teo Bell" }, " to reload offline."] },
] satisfies ListLine[];
