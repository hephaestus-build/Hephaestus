import type { NativeProps } from "@/domain/integrations/contract/native";
import type { Fact, Visible } from "@/domain/items/item-reference";
import type { EmojiInfo } from "@/integrations/slack/components/Emoji";
import { threadTime } from "@/integrations/slack/components/Timestamp";
import type { Activity } from "@/integrations/slack/examples/Activity";
import type { CanvasInfo, Task } from "@/integrations/slack/examples/Canvas";
import type { HuddleInfo } from "@/integrations/slack/examples/Huddle";
import izaPhoto from "@/integrations/slack/foundations/Brand/iza.svg?no-inline";
import poster from "@/integrations/slack/foundations/Brand/map.svg";
import noriPhoto from "@/integrations/slack/foundations/Brand/nori.svg";
import ridge from "@/integrations/slack/foundations/Brand/ridge.svg";
import switchPhoto from "@/integrations/slack/foundations/Brand/switch.svg";
import teoPhoto from "@/integrations/slack/foundations/Brand/teo.svg?no-inline";
import tram from "@/integrations/slack/foundations/Brand/tram.svg";
import type { ChannelInfo } from "@/integrations/slack/items/thread/Channel";
import type { Entry } from "@/integrations/slack/items/thread/Conversation";
import type { Attachment } from "@/integrations/slack/items/thread/File";
import type { PostedMessage, Replies } from "@/integrations/slack/items/thread/Message";
import type { Person } from "@/integrations/slack/items/thread/Person";
import type { ReactionInfo } from "@/integrations/slack/items/thread/Reaction";
import type { Discussion } from "@/integrations/slack/items/thread/Thread";
import { inStoryYear } from "@/stories/story-clock";

export const iza = { name: "Iza Mora", photo: izaPhoto } satisfies Person;
export const teo = { name: "Teo Bell", photo: teoPhoto } satisfies Person;
export const nori = { name: "Nori West", photo: noriPhoto } satisfies Person;
export const app = { name: "Switchyard", photo: switchPhoto, role: "App" } satisfies Person;
export const external = {
	...teo,
	organization: { name: "Ridge Transit", logo: ridge },
} satisfies Person;
export const maps = { name: "maps", visibility: "public" } satisfies ChannelInfo;
export const emoji = {
	eyes: { symbol: "👀", name: "eyes" },
	checked: { symbol: "✅", name: "white_check_mark" },
	thanks: { symbol: "🙏🏽", name: "pray, medium skin tone" },
	tram: { image: tram, name: "last_tram" },
	tada: { symbol: "🎉", name: "tada" },
	heart: { symbol: "❤️", name: "heart" },
	plus: { symbol: "👍", name: "+1" },
} satisfies Record<string, EmojiInfo>;
export const watching = { emoji: emoji.eyes, count: 3, mine: true } satisfies ReactionInfo;
export const replies = {
	people: [teo, nori, iza],
	count: 4,
	last: "today at 9:26 AM",
} satisfies Replies;
export const original = "Did anyone else lose their saved stops?";
export const corrected = "Did anyone else lose their saved stops after a reload?";
export const initial = {
	author: iza,
	time: "9:00 AM",
	state: "sent",
	text: original,
} satisfies PostedMessage;
export const report = { ...initial, state: "edited", text: corrected } satisfies PostedMessage;
export const root = {
	...report,
	reactions: [watching, { emoji: emoji.plus, count: 2 }],
	replies,
} satisfies PostedMessage;
export const response = {
	author: teo,
	time: "9:02 AM",
	state: "sent",
	text: "Yes. I still see them until I reopen the map.",
} satisfies PostedMessage;
export const details = {
	author: nori,
	time: "9:05 AM",
	state: "sent",
	text: ["We read ", { kind: "code", text: "stops" }, " before the local copy loads."],
} satisfies PostedMessage;
export const restored = {
	author: iza,
	time: "9:21 AM",
	state: "sent",
	text: "I moved the read. Can you try the same route again?",
} satisfies PostedMessage;
export const fix = "All four stops survive a reload now. Thanks for catching this.";
export const broadcast = {
	author: teo,
	time: "9:26 AM",
	state: "sent",
	text: fix,
	broadcast: { view: "channel", root: corrected },
	reactions: [
		{ emoji: emoji.checked, count: 3 },
		{ emoji: emoji.tram, count: 2, mine: true },
	],
} satisfies PostedMessage;
export const inThread = {
	...broadcast,
	time: threadTime(inStoryYear("06-09T09:26")),
	broadcast: { view: "thread", channel: "maps" },
} satisfies PostedMessage;
const dated = (message: PostedMessage, hour: string) => ({
	...message,
	time: threadTime(inStoryYear(`06-09T${hour}`)),
});
export const discussion = {
	channel: "maps",
	root: { ...dated(report, "09:00"), reactions: root.reactions },
	replies: [
		{ id: "confirm", message: dated(response, "09:02") },
		{ id: "cause", message: dated(details, "09:05") },
		{ id: "patch", message: dated(restored, "09:21") },
		{ id: "verify", message: inThread },
	],
} satisfies Discussion;
const mapPreview = { src: poster, alt: "The river route connects Quarry, Mill, Pier and Ridge." };
export const live = {
	state: "live",
	channel: "maps",
	duration: "4 min",
	topic: "Reload the river route",
	members: [
		{ person: iza, mic: "speaking" },
		{ person: nori, mic: "on", sharing: mapPreview },
		{ person: teo, mic: "muted" },
	],
	thread: { count: 1, people: [nori], last: "2 minutes ago" },
} satisfies HuddleInfo;
export const ended = {
	state: "ended",
	channel: live.channel,
	topic: live.topic,
	duration: "7 min",
	attended: live.members.map((member) => member.person),
	endedAt: "9:14 AM",
	thread: { ...live.thread, last: "today at 9:09 AM" },
} satisfies HuddleInfo;
export const tasks = [
	{ name: "Save the river route", done: true, assignee: iza, due: "Today" },
	{ name: "Reload with the map offline", done: true, assignee: teo, due: "Today" },
	{ name: "Repeat on a slow connection", done: false, assignee: nori, due: "Tomorrow" },
] satisfies Task[];
export const canvas = {
	title: "Saved stops",
	emoji: "🗺️",
	heading: "River route",
	text: "Save Quarry, Mill, Pier and Ridge. Reload the map.",
	access: "Can edit",
	collaborators: [iza],
} satisfies CanvasInfo;
export const checkedCanvas = {
	...canvas,
	collaborators: [iza, nori],
	text: [
		"Save Quarry, Mill, Pier and Ridge. ",
		{ kind: "highlight", text: "Reload the map offline." },
	],
	tasks: tasks.slice(0, 2),
} satisfies CanvasInfo;
export const canvasNote = {
	state: "sent",
	author: teo,
	text: "Do we also keep the stop order?",
	time: "9:17 AM",
} satisfies PostedMessage;
export const note = {
	...checkedCanvas,
	comment: { message: canvasNote, resolved: false },
} satisfies CanvasInfo;
export const clip = {
	kind: "video",
	poster: mapPreview.src,
	description: mapPreview.alt,
	duration: "0:18",
	transcript: "I’ve saved four stops. When I reload, only the purple line is left.",
} satisfies Attachment;
export const audio = {
	kind: "audio",
	duration: "0:12",
	wave: [
		3, 7, 5, 11, 16, 27, 13, 9, 20, 7, 5, 3, 7, 9, 15, 13, 8, 12, 22, 29, 25, 11, 15, 19, 10, 5, 4,
		2, 7, 12, 23, 14, 9, 10, 7, 3, 6, 4, 2,
	],
	transcript: "Quarry, Mill, Pier, Ridge. They’re still in order.",
} satisfies Attachment;
export const snippet = {
	kind: "snippet",
	name: "restore-route.ts",
	language: "TypeScript",
	text: "const stops = await loadStops(route.id)\nmap.showStops(stops)",
} satisfies Attachment;
export const events = [
	{
		kind: "mention",
		unread: true,
		actor: iza,
		time: "9:01 AM",
		place: "#maps",
		excerpt: [{ kind: "attention", text: "@Teo Bell" }, " Do you have the river route handy?"],
	},
	{ kind: "reply", actor: nori, time: "9:05 AM", place: "#maps", excerpt: details.text },
	{ kind: "huddle", actor: iza, time: "9:07 AM", place: "#maps", excerpt: live.topic },
	{ kind: "canvas", actor: teo, time: "9:17 AM", place: "Saved stops", excerpt: canvasNote.text },
	{ kind: "pin", unread: true, actor: iza, time: "9:27 AM", place: "#maps", excerpt: fix },
	{
		kind: "react",
		unread: true,
		actor: nori,
		time: "9:28 AM",
		place: "#maps",
		emoji: emoji.tram,
		excerpt: fix,
	},
] satisfies [Activity, Activity, Activity, Activity, Activity, Activity];
export const inbox = [...events].reverse();
export const selectedInbox = inbox.map((event) => ({
	...event,
	selected: "unread" in event && event.unread,
}));
export const recordingEntry = {
	kind: "message",
	id: "recording",
	message: {
		author: teo,
		time: "9:04 AM",
		state: "sent",
		text: "Watch what happens at the end.",
	},
	attachment: clip,
} satisfies Entry;
export const pinnedReply = {
	kind: "message",
	id: "broadcast",
	message: { ...broadcast, notice: { pinnedBy: iza.name } },
} satisfies Entry;
export const timeline = [
	{ kind: "day", id: "day", label: "Today" },
	{ kind: "message", id: "opening", message: root },
	recordingEntry,
	{ kind: "huddle", id: "huddle", huddle: ended },
	{
		kind: "message",
		id: "runbook",
		message: { author: nori, time: "9:16 AM", state: "sent", text: "Here’s the route we used." },
		attachment: { kind: "canvas", name: canvas.title, excerpt: canvas.text },
	},
	{ kind: "unread", id: "unread" },
	pinnedReply,
] satisfies Entry[];
const origin = { sourceKey: "river", name: "Slack", provider: "SLACK" };
export const messageTarget = {
	to: {
		id: "msg-4",
		title: "Lost stops",
		nativeLabel: "Route report",
		kind: "chat.message",
		origin,
		availability: "AVAILABLE",
		noun: { one: "Message", many: "Messages" },
		place: {
			id: "maps",
			kind: "chat.channel",
			origin,
			availability: "AVAILABLE",
			nativeLabel: "#maps",
			noun: { one: "Channel", many: "Channels" },
		},
		state: { code: "EDITED", name: "Edited" },
	},
	facts: {
		at: inStoryYear("06-09T09:00"),
		people: [
			{
				role: { code: "AUTHOR", name: "Author" },
				person: {
					id: "iza",
					kind: "person",
					origin,
					availability: "AVAILABLE",
					title: iza.name,
					avatarUrl: iza.photo,
					noun: { one: "Person", many: "People" },
				},
			},
		],
		evidence: {
			kind: "message",
			text: corrected,
			replies: { count: replies.count, at: inStoryYear("06-09T09:26") },
		},
	},
} satisfies NativeProps;

const replyWriter = {
	role: { code: "MESSAGE_AUTHOR", name: "Message author" },
	person: {
		id: "teo",
		title: teo.name,
		avatarUrl: teo.photo,
		kind: "person",
		origin,
		availability: "AVAILABLE",
		noun: { one: "Person", many: "People" },
	},
} satisfies { role: Fact; person: Visible };
export const replyTarget = {
	to: {
		...messageTarget.to,
		id: "reply-1",
		title: response.text,
		nativeLabel: "Thread reply",
		state: undefined,
	},
	facts: {
		at: inStoryYear("06-09T09:02"),
		people: [...messageTarget.facts.people, replyWriter],
		evidence: { kind: "message", text: response.text },
	},
} satisfies NativeProps;
export const privateConnect = {
	...messageTarget.to.place,
	traits: [
		{ code: "PRIVATE", name: "Private" },
		{ code: "SLACK_CONNECT", name: "Slack Connect" },
	],
} satisfies NativeProps["to"];
