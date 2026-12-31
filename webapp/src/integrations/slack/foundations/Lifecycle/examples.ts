import type { NativeProps } from "@/integrations/native";
import type { EmojiInfo } from "@/integrations/slack/components/Emoji";
import { threadTime } from "@/integrations/slack/components/Timestamp";
import izaPhoto from "@/integrations/slack/foundations/Brand/iza.svg?no-inline";
import poster from "@/integrations/slack/foundations/Brand/map.svg";
import noriPhoto from "@/integrations/slack/foundations/Brand/nori.svg";
import ridge from "@/integrations/slack/foundations/Brand/ridge.svg";
import switchPhoto from "@/integrations/slack/foundations/Brand/switch.svg";
import teoPhoto from "@/integrations/slack/foundations/Brand/teo.svg?no-inline";
import tram from "@/integrations/slack/foundations/Brand/tram.svg";
import type { ChannelInfo } from "@/integrations/slack/items/thread/Channel";
import type { Attachment } from "@/integrations/slack/items/thread/File";
import type { PostedMessage, Replies } from "@/integrations/slack/items/thread/Message";
import type { Person } from "@/integrations/slack/items/thread/Person";
import type { ReactionInfo } from "@/integrations/slack/items/thread/Reaction";
import type { Fact, Visible } from "@/lib/item-reference";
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
const mapPreview = { src: poster, alt: "The river route connects Quarry, Mill, Pier and Ridge." };
export const canvas = {
	title: "Saved stops",
	text: "Save Quarry, Mill, Pier and Ridge. Reload the map.",
};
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
