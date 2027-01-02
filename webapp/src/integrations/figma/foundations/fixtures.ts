import type { NativeProps } from "@/domain/integrations/contract/native";
import { devStates } from "@/integrations/figma/components/states";
import type { Layer } from "@/integrations/figma/examples/Design";
import type { Variable } from "@/integrations/figma/examples/VariableCollection";
import type { Activity, Participant, Thread } from "@/integrations/figma/items/board/Collaboration";
import type { FigJamExcerpt, Sticky, Vote } from "@/integrations/figma/items/board/FigJam";
import type { BoardElement } from "@/integrations/figma/items/board/Preview";
import { formatDateTime } from "@/lib/dates";
import { exampleReference } from "@/stories/integrations/test-data";
import { hoursBefore, minutesBefore } from "@/stories/story-clock";

export const lea = { name: "Lea", color: "green" } satisfies Participant;
export const sol = { name: "Sol", color: "violet" } satisfies Participant;
export const ren = { name: "Ren", color: "blue" } satisfies Participant;
export const ivy = { name: "Ivy", color: "pink" } satisfies Participant;
export const fileName = "Trail maps";
export const branchName = "Offline maps";
export const frameName = "Copper Pass";
export const pages = [{ name: "Cover" }, { name: "Routes", selected: true }, { name: "Archive" }];
export const autoLayout = {
	width: "Hug",
	height: "Fill",
	gap: 16,
	flow: "horizontal",
	horizontal: 0,
	vertical: 0,
	position: "top left",
	clip: true,
} as const;
export const layers = [
	{ kind: "section", name: "Offline", expanded: true },
	{ kind: "frame", name: frameName, expanded: true, depth: 1 },
	{ kind: "layout", name: "Route details", expanded: true, depth: 2 },
	{ kind: "text", name: "Copper Pass", depth: 3 },
	{ kind: "instance", name: "Save map", depth: 3, selected: true },
	{ kind: "vector", name: "Ridge line", depth: 2, visibility: "locked" },
	{ kind: "box", name: "Old cover", depth: 2, visibility: "hidden" },
] satisfies Layer[];
export const trailFile = {
	name: fileName,
	type: "design",
	edited: "Edited 18 minutes ago",
	branches: 2,
	starred: true,
} as const;
export const jamFile = {
	name: "Trail interviews",
	type: "jam",
	edited: "Edited yesterday",
} as const;
export const branch = { name: branchName, main: fileName, changes: 3 } as const;
export const reviewRequest = {
	author: lea,
	requestedAt: hoursBefore(3),
	message: "Check the download label before we merge.",
	reviewer: ren,
};
export const changes = {
	...reviewRequest,
	reply: { at: hoursBefore(2), message: "Show the download size on each route." },
};
export const renewed = {
	...reviewRequest,
	requestedAt: minutesBefore(75),
	message: "I added the download size. Check the label again.",
};
export const approved = {
	...renewed,
	reply: { at: minutesBefore(48), message: "I can see the size before I save the route." },
};
export const capturedAt = minutesBefore(18);
export const discussion = {
	state: "UNRESOLVED",
	comment: {
		person: ren,
		time: "2 hours ago",
		mention: "Lea",
		message: "Can I see the file size before I save the map?",
		reactions: [{ emoji: "👍", count: 2 }],
	},
	replies: [{ person: lea, time: "1 hour ago", message: "I added it next to the download icon." }],
} satisfies Thread;
export const historyTimes = {
	suggest: formatDateTime(changes.reply.at),
	merge: formatDateTime(minutesBefore(42)),
	version: formatDateTime(minutesBefore(30)),
	completed: formatDateTime(minutesBefore(24)),
	downloaded: formatDateTime(capturedAt),
};

export const activities = [
	{ action: "create", actor: lea, time: formatDateTime(hoursBefore(4)), target: branchName },
	{
		action: "request",
		actor: reviewRequest.author,
		time: formatDateTime(reviewRequest.requestedAt),
		target: branchName,
		note: reviewRequest.message,
	},
	{
		action: "mention",
		actor: discussion.comment.person,
		time: formatDateTime(minutesBefore(125)),
		target: frameName,
		note: discussion.comment.message,
	},
	{
		action: "suggest",
		actor: changes.reviewer,
		time: historyTimes.suggest,
		target: branchName,
		note: changes.reply.message,
	},
	{
		action: "resolve",
		actor: lea,
		time: formatDateTime(minutesBefore(80)),
		target: frameName,
		note: discussion.replies[0]?.message,
	},
	{
		action: "rerequest",
		actor: renewed.author,
		time: formatDateTime(renewed.requestedAt),
		target: branchName,
		note: renewed.message,
	},
	{
		action: "approve",
		actor: approved.reviewer,
		time: formatDateTime(approved.reply.at),
		target: branchName,
		note: approved.reply.message,
	},
	{ action: "merge", actor: lea, time: historyTimes.merge, target: fileName },
	{ action: "publish", actor: lea, time: formatDateTime(minutesBefore(39)), target: "Save map" },
	{ action: "ready", actor: lea, time: formatDateTime(minutesBefore(34)), target: frameName },
	{
		action: "version",
		actor: lea,
		time: historyTimes.version,
		target: frameName,
		note: "Show the size in MB.",
	},
	{ action: "completed", actor: sol, time: historyTimes.completed, target: frameName },
] satisfies Activity[];

export const notes = [
	{ text: "No signal after the first bend", paper: "yellow", author: lea.name },
	{ text: "I take a screenshot at home", paper: "pink", author: ren.name, stamps: ["heart"] },
	{ text: "Save the map offline", paper: "green", author: sol.name, stamps: ["plus", "star"] },
	{ text: "How big is the file?", paper: "violet", author: ivy.name, stamps: ["question"] },
] as const satisfies readonly Sticky[];
export const prompt = { prompt: "What should we try first?", limit: 3 };

const choices = [
	{ text: notes[2].text, paper: "violet", author: sol.name },
	{ text: "Print the route", paper: "pink", author: ren.name },
	{ text: "Text directions", paper: "blue", author: lea.name },
] as const satisfies readonly Sticky[];
export const voting = {
	...prompt,
	phase: "voting",
	voter: lea,
	options: [
		{ note: choices[0], mine: ["up"] },
		{ note: choices[1], mine: ["plus"] },
		{ note: choices[2], mine: [] },
	],
} satisfies Vote;
export const results = {
	...prompt,
	phase: "results",
	options: [
		{ note: choices[0], votes: 7, stamps: ["up", "heart", "plus", "star", "heart", "up", "star"] },
		{ note: choices[1], votes: 3, stamps: ["plus", "star", "up"] },
		{ note: choices[2], votes: 2, stamps: ["star", "heart"] },
	],
} satisfies Vote;
export const selection = [
	{
		kind: "figma.section",
		id: "8:1",
		label: "Section Trail interviews",
		text: ["Section: Trail interviews"],
	},
	{
		kind: "figma.sticky",
		id: "8:2",
		parentId: "8:1",
		label: "Sticky note",
		text: ["Sticky note: No signal after the first bend"],
	},
	{
		kind: "figma.shape",
		id: "8:3",
		parentId: "8:1",
		label: "Shape",
		text: ["Shape: Save the map offline"],
	},
	{
		kind: "figma.connector",
		id: "8:4",
		parentId: "8:1",
		label: "Connector “Try”",
		text: ["Connector “Try” from “No signal after the first bend” to “Save the map offline”"],
	},
	{
		kind: "figma.text",
		id: "8:5",
		parentId: "8:1",
		label: "Text",
		text: ["Text: Before leaving home"],
	},
	{
		kind: "figma.table",
		id: "8:6",
		parentId: "8:1",
		label: "Table, 2 rows × 2 columns",
		text: ["Table, 2 rows × 2 columns"],
	},
	{
		kind: "figma.cell",
		id: "8:6/1/1",
		parentId: "8:6",
		label: "Row 2, column 2",
		text: ["Row 2, column 2: Check storage"],
	},
] satisfies BoardElement[];
const source = { provider: "FIGMA", sourceKey: "workshop" };
export const snapshot = {
	to: exampleReference({ ...source, id: "maps", kind: "figma.board", title: jamFile.name }),
	facts: { evidence: { kind: "board", location: "Before leaving home", text: notes[2].text } },
} satisfies NativeProps;

const excerpt = {
	section: "Before leaving home",
	notes: [notes[0], { ...notes[2], fromPrevious: { label: "Try", route: "curved" } }],
} satisfies FigJamExcerpt;

export const boardExample = {
	to: snapshot.to,
	facts: {
		at: capturedAt,
		evidence: {
			kind: "board",
			location: excerpt.section,
			text: excerpt.notes.map((note) => note.text).join("\n"),
			board: excerpt,
		},
	},
} satisfies NativeProps;

export const framePreview = {
	to: exampleReference({
		...source,
		id: "copper",
		kind: "design.frame",
		noun: { one: "frame", many: "frames" },
		title: frameName,
		place: exampleReference({
			...source,
			id: "trails",
			kind: "design.file",
			noun: { one: "file", many: "files" },
			title: fileName,
		}),
		state: { code: "READY_FOR_DEV", name: devStates.READY_FOR_DEV.label },
	}),
	facts: {
		people: [
			{
				role: { code: "developer", name: "Developer" },
				person: exampleReference({ ...source, id: "sol", kind: "person", title: sol.name }),
			},
		],
	},
} satisfies NativeProps;

export const commentExample = {
	to: exampleReference({
		...source,
		id: "copper-comment",
		kind: "design.comment",
		noun: { one: "comment", many: "comments" },
		title: "Download size",
		place: framePreview.to,
		state: { code: "UNRESOLVED", name: "Unresolved" },
	}),
	facts: {
		people: [
			{
				role: { code: "COMMENT_AUTHOR", name: "Comment author" },
				person: exampleReference({ ...source, id: "ren", kind: "person", title: ren.name }),
			},
		],
		evidence: {
			kind: "comment",
			text: discussion.comment.message,
			quote: "Save map",
			replies: { count: discussion.replies.length, at: minutesBefore(84) },
		},
	},
} satisfies NativeProps;
export const variables = [
	{
		name: "Surface / Base",
		type: "color",
		light: { type: "color", color: "sand" },
		dark: { type: "color", color: "night" },
	},
	{
		name: "Foreground / Action",
		type: "color",
		light: { type: "alias", name: "Forest / 900" },
		dark: { type: "alias", name: "Mint / 100" },
	},
	{
		name: "Radius / Pill",
		type: "number",
		light: { type: "number", value: 20 },
		dark: { type: "number", value: 20 },
	},
	{
		name: "Show elevation",
		type: "boolean",
		light: { type: "boolean", enabled: true },
		dark: { type: "boolean", enabled: false },
	},
	{
		name: "Map style",
		type: "string",
		light: { type: "string", text: "Terrain" },
		dark: { type: "string", text: "Contours" },
	},
] satisfies Variable[];
