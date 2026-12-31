import { FeatherIcon } from "lucide-react";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import type { LibraryAdapter } from "@/integrations/define-integration";
import { providerGrammar } from "@/integrations/items/grammar";
import type { VisibleRef } from "@/integrations/items/ladder";
import { feedbackOn, reviewOf, type Part, type Relation } from "@/integrations/items/relations";
import {
	articleRef,
	merge as labRequest,
	pull as hubRequest,
	mirror,
} from "@/integrations/items/token-examples";
import type { WorkOption } from "@/lib/work-options";
import { exampleReference as ref } from "./test-data";

// Story fixtures only. A second document service adds no case to a component.
export const quillroom = {
	provider: "QUILLROOM",
	name: "Quillroom",
	mark: FeatherIcon,
} satisfies LibraryAdapter;

const hub = { provider: "GITHUB", connectionId: 11 };
const lab = { provider: "GITLAB", connectionId: 12, serverUrl: "https://code.example.org" };
const otherLab = {
	provider: "GITLAB",
	connectionId: 13,
	serverUrl: "https://research.example.org",
};
const slack = { provider: "SLACK", connectionId: 14 };
const outline = { provider: "OUTLINE", connectionId: 15 };
const figma = { provider: "FIGMA", connectionId: 16 };
const quill = { provider: quillroom.provider, connectionId: 17 };
const noun = (one: string, many = `${one}s`) => ({ one, many });

function option(
	{ provider }: { provider: string },
	kind: string,
	one: string,
	part: string,
	label: string,
	event = "updated",
): WorkOption {
	return {
		key: `${provider.toLowerCase()}.${one.replaceAll(" ", "_")}`,
		statuses: [],
		group: kind.split(".")[0] ?? kind,
		peopleRoles: ["AUTHOR"],
		provider,
		kind,
		name: noun(one),
		part: noun(part),
		events: [{ key: `${kind}.${event}`, label, versionScheme: "CONTENT_DIGEST" }],
		onWork: [],
		roles: ["AUTHOR"],
	};
}
export const kinds = [
	option(hub, "scm.pull_request", "pull request", "file", "Pull request opened", "opened"),
	option(lab, "scm.pull_request", "merge request", "file", "Merge request opened", "opened"),
	option(hub, "scm.issue", "issue", "comment", "Issue opened", "opened"),
	option(lab, "scm.issue", "issue", "comment", "Issue opened", "opened"),
	option(lab, "scm.pull_request_review", "review", "comment", "Review submitted", "submitted"),
	option(slack, "chat.thread", "thread", "message", "Thread started", "started"),
	option(outline, "docs.document", "document", "section", "Document published"),
	option(figma, "design.board", "board", "card", "Board shared"),
	option(quill, "docs.document", "document", "section", "Document published"),
	option(quill, "chat.thread", "thread", "message", "Thread started", "started"),
];
export const grammar = providerGrammar({ kinds }, [quillroom]);

export const categories = kinds.map(grammar.kind);
export const accounts = [
	ref({ ...hub, kind: "account", title: "Ari Rowan", nativeLabel: "@ari-r", id: "51" }),
	ref({
		...lab,
		kind: "account",
		title: "Ari Rowan",
		nativeLabel: "@arowan",
		id: "52",
		host: "code.example.org",
	}),
];
export const merge = labRequest;
export const pull = hubRequest;
export const issue = ref({
	...hub,
	sourceKey: pull.origin.sourceKey,
	host: pull.origin.host,
	id: "3",
	kind: "scm.issue",
	title: "Saved stops disappear after a reload",
	nativeLabel: "#41",
	place: pull.place,
	state: { code: "OPEN", name: "Open" },
	url: "https://git.example.org/atlas/web/issues/41",
});
export const thread = ref({
	...slack,
	id: "4",
	kind: "chat.thread",
	title: "Where did the stops go?",
	path: "#maps",
	url: "https://chat.example.org/maps/p41",
});
export const notes = ref({
	...outline,
	id: "5",
	kind: "docs.document",
	title: "Crossing the river",
	path: "Field notes",
	url: "https://notes.example.org/river",
});
export const board = ref({
	...figma,
	id: "6",
	kind: "design.board",
	title: "Journey maps",
	url: "https://design.example.org/board/route",
});
export const review = {
	...ref({
		...lab,
		id: "7",
		kind: "scm.pull_request_review",
		title: "Keep the first stop too",
		nativeLabel: "Review of !18",
		place: merge.place,
		url: "https://code.example.org/atlas/web/-/merge_requests/18#note_28",
	}),
	origin: merge.origin,
	parentId: merge.id,
};
export const seminar = [
	articleRef,
	{
		...articleRef,
		id: "9",
		kind: "chat.thread",
		noun: noun("thread"),
		title: "Can we quote a recorded interview?",
		state: undefined,
		url: "https://seminar.example.org/discuss/consent",
	},
	notes,
	{
		...thread,
		id: "10",
		title: "Who can transcribe the first interview?",
		path: "#fieldwork",
		url: "https://chat.example.org/fieldwork/p99",
	},
] satisfies VisibleRef[];
export const rows = [
	merge,
	pull,
	thread,
	issue,
	notes,
	board,
	review,
	{ ...mirror, title: "Let guests save a route", state: { code: "DRAFT", name: "Draft" } },
	{
		...issue,
		id: "12",
		origin: merge.origin,
		place: merge.place,
		nativeLabel: "#9",
		title: "Use miles on the printed map",
		url: "https://code.example.org/atlas/web/-/issues/9",
		state: { code: "CLOSED", name: "Closed" },
	},
	{
		...pull,
		id: "13",
		nativeLabel: "#21",
		title: "Label the stops",
		url: "https://git.example.org/atlas/web/pull/21",
		state: { code: "OPEN", name: "Open" },
	},
] satisfies VisibleRef[];
export const sources = [pull, merge, mirror, thread, notes, board, articleRef].map(
	({ origin }) => ({
		...grammar.source(origin),
		server: origin.host,
		sourceKey: origin.sourceKey,
	}),
);
const request = merge;
const response = review;
function file(line: number): Part {
	return {
		work: request,
		location: {
			type: "file",
			citation: {
				path: "src/route.ts",
				startLine: line,
				endLine: line,
				side: "NEW",
				commit: "ae7b531",
			},
		},
	};
}
export const parts: Part[] = [
	file(17),
	file(38),
	file(92),
	{
		work: notes,
		location: { type: "section", heading: "Crossing the river", paragraph: 2 },
	},
	{ work: thread, location: { type: "message", position: 4 } },
	{ work: board, location: { type: "card", section: "Arrivals", name: "Last stop" } },
];
const problem = issue;
export const related: Relation[] = [
	{ type: "led-to", from: thread, to: problem },
	{ type: "closes", from: pull, to: problem },
	{ type: "closes", from: request, to: problem },
];
export const feedback = [
	reviewOf(response, request),
	feedbackOn(response, file(17), "ABSENT"),
	feedbackOn(response, file(38), "UPDATED"),
	feedbackOn(response, file(92), "UNCHANGED"),
].filter((value) => value !== undefined);

function catalog(
	facts: Parameters<typeof grammar.source>[0],
	scope: string,
): IntegrationCatalogEntry {
	const source = grammar.source(facts);
	return {
		reference: ref({
			provider: source.provider ?? "",
			id: String(source.connectionId),
			kind: "tool",
			title: source.name,
			host: source.server,
		}),
		connectionId: source.connectionId,
		kind: source.provider ?? "",
		displayName: source.name,
		severalConnections: source.provider === "GITHUB" || source.provider === "GITLAB",
		scope: noun(scope),
		connectionState: "ACTIVE",
		credentialsStored: true,
		managedAtProvider: false,
		nextAction: "SYNC",
	};
}
export const beforeSetup = {
	...catalog(slack, "workspace"),
	connectionId: undefined,
	connectionState: undefined,
	credentialsStored: false,
	nextAction: "CONNECT",
} satisfies IntegrationCatalogEntry;
export const connections: IntegrationCatalogEntry[] = [
	catalog(hub, "organization"),
	{
		...catalog(lab, "group"),
		problem: {
			type: "ACCESS",
			action: "RECONNECT",
			repair: "Restore access to the project.",
			projects: ["atlas/web"],
		},
		nextAction: "RECONNECT",
	},
	{
		...catalog(otherLab, "group"),
		connectionState: "DISCONNECTED",
		credentialsStored: false,
		nextAction: "RECONNECT",
	},
	beforeSetup,
	catalog(outline, "collection"),
	{
		...catalog(figma, "team"),
		managedAtProvider: true,
		credentialsStored: false,
		nextAction: "NONE",
	},
	catalog(quill, "seminar"),
];
