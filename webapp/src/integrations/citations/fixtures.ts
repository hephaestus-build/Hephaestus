import type { EvidencePiece, EvidenceTurn } from "@/api/types.gen";
import { exampleReference } from "@/stories/integrations/test-data";
import { minutesBefore } from "@/stories/story-clock";

const github = { provider: "GITHUB", host: "git.harbor.example" };
const gitlab = { provider: "GITLAB", host: "forge.harbor.example" };
const repository = exampleReference({
	...github,
	kind: "scm.repository",
	id: "4",
	title: "harbor/timetable",
});
const project = exampleReference({
	...gitlab,
	kind: "scm.repository",
	id: "5",
	title: "harbor/stations",
});
const pull = exampleReference({
	...github,
	kind: "scm.pull_request",
	id: "93",
	nativeLabel: "#93",
	place: repository,
});
const merge = exampleReference({
	...gitlab,
	kind: "scm.pull_request",
	id: "28",
	nativeLabel: "!28",
	place: project,
});
const observedAt = minutesBefore(19);

function comment(source: typeof pull, id: string, login: string, text: string, minutes: number) {
	const { provider, host } = source.origin;
	return {
		message: exampleReference({
			provider,
			host,
			kind: "comment",
			id,
			place: source,
			noun: { one: "comment", many: "comments" },
		}),
		author: exampleReference({ provider, host, kind: "person", id: login, nativeLabel: login }),
		text,
		sentAt: minutesBefore(minutes),
	} satisfies EvidenceTurn;
}

const suggestion = "return arrival < departure;";
export const diff = {
	kind: "DIFF",
	lines: [],
	source: pull,
	path: "packages/timetable/src/overnight.ts",
	side: "NEW",
	startLine: 43,
	endLine: 43,
	hunk: "@@ -42,3 +42,3 @@\n export function overnight(arrival, departure) {\n-  return arrival === departure;\n+  return arrival <= departure;\n }",
	observedAt,
	version: "c86e43937220ed42281582a92f2ea31f56644138",
	comment: comment(pull, "6", "lane", ["```suggestion", suggestion, "```"].join("\n"), 33),
	suggestion,
	omissions: ["Only the hunk around this line appears here."],
} satisfies EvidencePiece;

export const conversation = {
	kind: "THREAD",
	source: pull,
	selected: 0,
	turns: [
		diff.comment,
		comment(
			pull,
			"7",
			"robin",
			"Right, those times can match at a short stop. I’ll add that test.",
			28,
		),
	],
	observedAt,
	resolved: false,
	omissions: ["Only nearby comments from the reviewed discussion appear here."],
} satisfies EvidencePiece;

export const discussion = {
	kind: "THREAD",
	source: merge,
	selected: 1,
	turns: [
		comment(merge, "81", "jun", "What happens on the last train of the day?", 45),
		comment(
			merge,
			"82",
			"lena",
			"It leaves at 23:57 and arrives at 00:04. Keep the date next to each time.",
			39,
		),
		comment(merge, "83", "jun", "Added both dates and a case for the midnight crossing.", 24),
	],
	resolved: true,
	observedAt,
	omissions: conversation.omissions,
} satisfies EvidencePiece;

const channel = exampleReference({
	provider: "SLACK",
	kind: "channel",
	id: "C1",
	title: "station-displays",
	noun: { one: "channel", many: "channels" },
});
function message(id: string, person: string, text: string, minutes: number) {
	return {
		message: exampleReference({
			provider: "SLACK",
			kind: "message",
			id,
			place: channel,
			noun: { one: "message", many: "messages" },
		}),
		author: exampleReference({ provider: "SLACK", kind: "person", id: person, title: person }),
		sentAt: minutesBefore(minutes),
		text,
	} satisfies EvidenceTurn;
}

export const messages = {
	kind: "MESSAGE",
	source: exampleReference({ provider: "SLACK", kind: "chat.thread", id: "T1", place: channel }),
	observedAt,
	selected: 1,
	turns: [
		message("m1", "Nico Chen", "The platform signs still say Friday for the 00:04 arrival.", 66),
		message(
			"m2",
			"Rae Bell",
			"I can reproduce it on the eastbound route.\nThe <time> element still has Friday’s date.",
			62,
		),
		message("m3", "Nico Chen", "I’ll check the westbound route before we update both signs.", 55),
	],
	omissions: ["Only nearby messages that are available appear here. Reactions aren’t included."],
} satisfies EvidencePiece;

export const passage = {
	kind: "PASSAGE",
	source: exampleReference({
		provider: "OUTLINE",
		kind: "docs.document",
		id: "d1",
		title: "Overnight service",
		host: "notes.harbor.example",
	}),
	headings: ["Platform signs", "Trips across midnight"],
	text: "Use local times at each stop.\nShow the date when the train crosses midnight.\nRepeat it beside the arrival time.",
	quote: "Show the date when the train crosses midnight.",
	observedAt,
	omissions: ["Only the lines around this quote appear here."],
} satisfies EvidencePiece;

const sectionId = "v3/1:1";
function element(kind: string, id: string, noun: string) {
	return exampleReference({ provider: "FIGMA", kind, id, noun: { one: noun, many: `${noun}s` } });
}
export const board = {
	kind: "SECTION",
	source: exampleReference({ provider: "FIGMA", kind: "design.board", id: "4" }),
	version: "v3",
	selectedId: "v3/1:3",
	nodes: [
		{ element: element("section", sectionId, "section"), text: "Night service" },
		{
			element: element("sticky", "v3/1:2", "sticky note"),
			text: "Depart 23:57 on Friday",
			parentId: sectionId,
		},
		{
			element: element("sticky", "v3/1:3", "sticky note"),
			text: "Arrive 00:04 on Saturday",
			parentId: sectionId,
		},
		{
			element: element("connector", "v3/1:4", "connector"),
			text: "7 minutes",
			parentId: sectionId,
			fromId: "v3/1:2",
			toId: "v3/1:3",
		},
		{ element: element("table", "v3/1:5", "table"), parentId: sectionId },
		{ element: element("cell", "v3/1:6", "cell"), text: "Eastbound", parentId: "v3/1:5" },
	],
	omissions: [
		"This excerpt shows up to 40 elements from the submitted section. Colors and votes aren’t available.",
	],
} satisfies EvidencePiece;

export const header = {
	kind: "HEADER",
	source: {
		...pull,
		title: "Show both dates on overnight trips",
		url: "https://git.harbor.example/harbor/timetable/pull/93",
	},
	base: exampleReference({
		...github,
		id: "base",
		kind: "branch",
		nativeLabel: "main",
		noun: { one: "branch", many: "branches" },
	}),
	head: exampleReference({
		...github,
		id: "head",
		kind: "branch",
		nativeLabel: "routes/overnight",
		noun: { one: "branch", many: "branches" },
	}),
	observedAt,
	version: diff.version,
	checks: [
		exampleReference({
			...github,
			kind: "check",
			id: "51",
			title: "Timetable examples",
			noun: { one: "check", many: "checks" },
			state: { code: "FAILURE", name: "Failed", observedAt: minutesBefore(22) },
			traits: [{ code: "GROUP", name: "Unit tests" }],
		}),
	],
	omissions: [
		"The stored header can differ from the version reviewed.",
		"The current state isn’t available.",
	],
} satisfies EvidencePiece;

export const feedback = {
	kind: "COMMENT",
	source: merge,
	observedAt,
	text: "You named both dates and gave a concrete example. That makes the midnight case easy to test.",
	omissions: ["This preview omits the delivery footer. The comment on the work may have changed."],
} satisfies EvidencePiece;
