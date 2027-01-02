import type { NativeProps } from "@/domain/integrations/contract/native";
import type { Person } from "@/integrations/outline/components/Avatar";
import { relativeTime } from "@/integrations/outline/components/Timestamp";
import type { Thread } from "@/integrations/outline/items/document/CommentThread";
import type { Member } from "@/integrations/outline/items/document/Contributors";
import type { PageDetails } from "@/integrations/outline/items/document/DocumentPage";
import type { DocumentSummary } from "@/integrations/outline/items/document/DocumentRow";
import type { HistoryEntry, Revision } from "@/integrations/outline/items/document/RevisionHistory";
import { formatShortDay, formatDate, formatTime } from "@/lib/dates";
import { STORY_NOW, minutesBefore } from "@/stories/story-clock";

export const mira = { id: "mira", name: "Mira Vale", color: "blue" } satisfies Person;
export const sol = { id: "sol", name: "Sol Marin", color: "green" } satisfies Person;
export const rue = { id: "rue", name: "Rue Bell", color: "pink" } satisfies Person;
export const orin = { id: "orin", name: "Orin Wells", color: "orange" } satisfies Person;
export const editors = [mira, sol, rue] as const;
export const team = [
	{ person: mira, role: "Admin" },
	{ person: sol, role: "Editor" },
	{ person: rue, role: "Editor" },
	{ person: { id: "lio", name: "Lio Kay", color: "violet" }, role: "Viewer" },
	{ person: orin, role: "Guest" },
] satisfies Member[];
export const publicLink = {
	state: "published",
	host: "notes.example.org",
	slug: "river-crossing",
} as const;
export const inherited = {
	state: "inherited",
	source: "collection",
	title: "Field notes",
	url: "https://notes.example.org/s/field-notes/doc/the-last-ferry-qY3bQx8Mtz",
} as const;
export const permissions = [
	{ person: mira, role: "Owner" },
	{ person: rue, role: "Can edit" },
	{ group: "Night crew", role: "View only" },
] satisfies Member[];

export const field = {
	name: "Field notes",
	description: "Routes we’ve walked, ridden or sailed.",
	icon: "collection",
	color: "#0366D6",
	documentCount: 28,
};
export const audience = { collection: field, permission: "Can view" } as const;
export const crossings = { title: "River crossings", emoji: "🌊" };
export const ramp = { title: "Step-free route", emoji: "♿" };
export const quay = { title: "East Quay", emoji: "📍" };
export const path = [field.name, crossings.title, quay.title];
export const update = { actor: sol.name, action: "updated", time: "12 minutes ago" } as const;
export const ferry = {
	title: "The last ferry",
	emoji: "⛴️",
	path,
	collection: field,
	change: update,
	comments: 0,
	viewers: 6,
} satisfies PageDetails;
export const row = {
	title: ferry.title,
	emoji: ferry.emoji,
	collection: field.name,
	change: update,
	starred: true,
	viewed: "Viewed 5 mins ago",
} satisfies DocumentSummary;
export const longTitle =
	"Which entrance to use at East Quay while the footbridge and the riverside path are closed for repairs";
export const before = "Be at the gate by 21:45.";
export const after = "Be at the gate by 21:40. The boat leaves at 21:45.";
export const results = [
	{ ...ferry, place: "Field notes / East Quay", context: after },
	{
		...ferry,
		place: "Crew handbook / Closing up",
		context: "The last ferry leaves from the west bank in winter.",
		archived: true,
	},
];
export const change = {
	before: "Be at the gate by ",
	removed: "21:45.",
	inserted: "21:40. The boat leaves at 21:45.",
	after: "",
};
function posted(minutes: number) {
	const at = minutesBefore(minutes);
	return { time: relativeTime(at, STORY_NOW), createdAt: at.getTime() };
}
export const question = {
	anchor: before,
	root: {
		author: sol,
		...posted(52),
		text: "Is that the last time you can board, or the time the boat leaves?",
	},
	replies: [],
} satisfies Thread;
export const answer = {
	...question,
	replies: [
		{
			author: mira,
			...posted(45),
			text: "I checked the sign. They close the gate five minutes before they leave.",
			edited: true,
			reactions: [{ emoji: "👍", people: [sol, rue], mine: true }],
		},
		{ author: rue, ...posted(38), text: "I’ll put both times in the guide." },
	],
} satisfies Thread;
export const resolved = {
	...answer,
	resolution: { by: sol, time: "32 mins ago" },
} satisfies Thread;
export const reopened = {
	...answer,
	replies: [
		...answer.replies,
		{ author: sol, ...posted(18), text: "Does the same rule apply on Sundays?" },
	],
} satisfies Thread;
export const finalThread = {
	...reopened,
	replies: [
		...reopened.replies,
		{ author: rue, ...posted(15), text: "Yes. I checked the Sunday timetable too." },
	],
	resolution: { by: sol, time: "10 mins ago" },
} satisfies Thread;
export const tasks = [
	{ text: "Check the weekday timetable", done: true },
	{ text: "Check the Sunday timetable", done: true },
	{ text: "Walk the ramp at low tide", done: false },
];
export const routeTable = {
	headings: ["Day", "Gate closes", "Boat leaves"],
	rows: [
		["Mon–Sat", "21:40", "21:45"],
		["Sun", "21:40", "21:45"],
	],
};
export const sections = [
	{ level: 1, title: "East Quay" },
	{ level: 2, title: "Last boarding", current: true },
	{ level: 3, title: "On Sundays" },
	{ level: 2, title: "From the station" },
	{ level: 1, title: "West Quay" },
] as const;
export const reportDate = formatDate(minutesBefore(70));
export const template = {
	title: "Crossing report",
	scope: field.name,
	fields: [
		{ label: "Stop", placeholder: "Name on the sign" },
		{ label: "Last boarding", placeholder: "Time the gate closes" },
	],
};
export const templates = [
	{ title: "Route survey" },
	{ title: template.title },
	{ title: "Shift notes" },
];
function collectionTree(atQuay: boolean) {
	const selected = { title: ferry.title, emoji: ferry.emoji, current: true };
	return {
		...field,
		documents: [
			{
				...crossings,
				children: [
					...(atQuay ? [] : [selected]),
					{
						...quay,
						children: [...(atQuay ? [selected] : []), ramp, { title: "Low tide", draft: true }],
					},
					{ title: "West Quay", collapsed: true, children: [{ title: "Dock B" }] },
				],
			},
			{ title: "Night buses", emoji: "🚌" },
		],
	};
}
export const beforeMove = collectionTree(false);
export const afterMove = collectionTree(true);
export const trees = [
	afterMove,
	{ name: "Crew handbook", private: true, icon: "collection", color: "#9E5CF7" },
	{ name: "Route maps", icon: "🌐", color: null },
];
function stamp(minutes: number) {
	const date = minutesBefore(minutes);
	return `${formatShortDay(date)}, ${formatTime(date)}`;
}
export const previous = {
	id: "boarding",
	version: "previous",
	editors: [rue, mira],
	time: stamp(35),
} satisfies Revision;
export const current = {
	id: "sunday",
	version: "current",
	editors: [sol],
	time: stamp(12),
} satisfies Revision;
export const revisions = [
	current,
	previous,
	{ event: "documents.add_user", actor: mira.name, person: rue.name, time: "43 mins ago" },
	{ event: "documents.publish", actor: mira.name, time: "1 hour ago" },
	{ id: "first", version: "previous", editors: [mira], time: stamp(70) },
] satisfies HistoryEntry[];

export const unpublish = {
	event: "documents.unpublish",
	actor: mira.name,
	time: posted(56).time,
} as const;
export const archiveEvent = {
	event: "documents.archive",
	actor: sol.name,
	time: posted(9).time,
} as const;
export const restored = {
	event: "documents.unarchive",
	actor: sol.name,
	time: posted(8).time,
} as const;
export const deleted = {
	event: "documents.delete",
	actor: mira.name,
	time: posted(6).time,
} as const;
export const retrieved = {
	event: "documents.restore",
	actor: mira.name,
	time: posted(4).time,
} as const;
export const deletedVersion = { version: "deleted", time: posted(3).time } as const;
export const archived = {
	state: "ARCHIVED",
	actor: archiveEvent.actor,
	time: archiveEvent.time,
	reason: "The winter timetable replaced this guide.",
} as const;
export const removed = {
	state: "DELETED",
	actor: deleted.actor,
	time: deleted.time,
	daysLeft: 30,
} as const;
export const retired = [
	archiveEvent,
	current,
	{ event: "documents.move", actor: rue.name, time: posted(26).time },
	...revisions.slice(1),
] satisfies HistoryEntry[];

const origin = {
	sourceKey: "guide",
	provider: "OUTLINE",
	name: "Outline",
	host: "notes.example.org",
};
export const reference = {
	availability: "AVAILABLE",
	id: "crossing",
	kind: "outline.document",
	origin,
	noun: { one: "document", many: "documents" },
	title: ferry.title,
	state: { code: "ACTIVE", name: "Active" },
	place: {
		availability: "AVAILABLE",
		id: "notes",
		kind: "docs.collection",
		origin,
		noun: { one: "collection", many: "collections" },
		title: field.name,
	},
} satisfies NativeProps["to"];
export const evidence = {
	people: [
		{
			role: { code: "CREATOR", name: "Creator" },
			person: {
				availability: "AVAILABLE",
				id: "author",
				kind: "person",
				origin,
				noun: { one: "person", many: "people" },
				title: mira.name,
			},
		},
	],
	evidence: { kind: "passage", location: "East Quay / Last boarding", text: after },
} satisfies NativeProps["facts"];

export const dockStats = { words: 482, characters: 2610, paragraphs: 19, minutes: 3 };
export const crew = [
	{ person: mira, role: "Creator" },
	{ person: sol, role: "Last edited" },
	{ person: rue, role: "Previously edited" },
] satisfies Member[];
const rampUpdate = { actor: rue.name, action: "updated", time: "1 day ago" } as const;
export const pins = [
	{ page: ferry, time: update.time },
	{ page: ramp, time: rampUpdate.time },
];
export const recent = [
	row,
	{
		...ramp,
		change: rampUpdate,
		collection: field.name,
		viewed: "Never viewed",
		tasks: { completed: 2, total: 3 },
	},
	{
		...quay,
		collection: field.name,
		change: { actor: mira.name, action: "published", time: "2 days ago" },
		nested: 3,
	},
	{
		title: "Low tide",
		empty: true,
		draft: true,
		change: { actor: "You", action: "created", time: "4 days ago" },
	},
	{
		title: "Summer departures",
		change: { actor: sol.name, action: "archived", time: "3 weeks ago" },
	},
] satisfies DocumentSummary[];
export const side = {
	workspace: "Harbor guide",
	drafts: 2,
	starred: [crossings, ramp],
	collections: trees,
	logo: "⚓",
};
export const desk = {
	sidebar: side,
	editors,
	page: ferry,
	heading: "Last boarding",
	intro: after,
	table: routeTable,
	tasks,
	tip: "If you have a bike, use the second ramp.",
	code: "EQ-04",
	stats: dockStats,
};
export const comparison = {
	page: {
		title: ferry.title,
		path,
		emoji: ferry.emoji,
		change: { actor: rue.name, action: "updated", time: "35 minutes ago" },
	},
	entries: revisions,
	selected: previous.id,
	sections: [
		{ heading: "Last boarding", change },
		{
			heading: "From the station",
			change: {
				before: "Follow the ",
				removed: "green",
				inserted: "blue",
				after: " rail to the gate.",
			},
		},
	],
} as const;
export const focusedReply = { person: sol, text: "Does this apply on Sundays too?" };
export const notes = {
	page: { ...ferry, change: { actor: mira.name, action: "published", time: "1 hour ago" } },
	thread: answer,
	heading: "Last boarding",
	paragraph: "Meet the crew beside the ticket office.",
} as const;
export const site = {
	icon: side.logo,
	title: "Harbor guide",
	modified: true,
	contents: true,
	indexing: false,
	subscriptions: false,
};
export const excerpt = {
	to: reference,
	headings: ["East Quay", "Last boarding"],
	text: after,
	quote: "21:40",
};
