import type { HostCaptureElement } from "@/api/types.gen";
import { devStates } from "@/integrations/figma/components/states";
import type { Participant, Thread } from "@/integrations/figma/items/board/Collaboration";
import type { FigJamExcerpt, Sticky, Vote } from "@/integrations/figma/items/board/FigJam";
import type { NativeProps } from "@/integrations/native";
import { exampleReference } from "@/stories/integrations/test-data";
import { hoursBefore, minutesBefore } from "@/stories/story-clock";

export const lea = { name: "Lea", color: "green" } satisfies Participant;
export const sol = { name: "Sol", color: "violet" } satisfies Participant;
export const ren = { name: "Ren", color: "blue" } satisfies Participant;
export const ivy = { name: "Ivy", color: "pink" } satisfies Participant;
export const fileName = "Trail maps";
export const branchName = "Offline maps";
export const frameName = "Copper Pass";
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
] satisfies HostCaptureElement[];
const source = { provider: "FIGMA", sourceKey: "workshop" };
export const snapshot = {
	to: exampleReference({ ...source, id: "maps", kind: "design.board", title: jamFile.name }),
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
