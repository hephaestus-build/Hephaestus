import { FeatherIcon } from "lucide-react";

import type { LibraryAdapter } from "@/domain/integrations/contract/define-integration";
import { providerGrammar } from "@/domain/items/grammar";
import type { VisibleRef } from "@/domain/items/ladder";
import {
	articleRef,
	merge as labRequest,
	pull as hubRequest,
	mirror,
} from "@/domain/items/token-fixtures";
import type { WorkOption } from "@/domain/items/work-options";
import { exampleReference as ref } from "./test-data";

// Story fixtures only. A second document service adds no case to a component.
export const quillroom = {
	provider: "QUILLROOM",
	name: "Quillroom",
	mark: FeatherIcon,
} satisfies LibraryAdapter;

const hub = { provider: "GITHUB", connectionId: 11 };
const lab = { provider: "GITLAB", connectionId: 12, serverUrl: "https://code.example.org" };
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
	practiceKind?: string,
): WorkOption {
	return {
		key: `${provider.toLowerCase()}.${one.replaceAll(" ", "_")}`,
		statuses: [],
		practiceKind,
		group: kind.split(".")[0] ?? kind,
		peopleRoles: ["AUTHOR"],
		provider,
		kind,
		name: noun(one),
		part: noun(part),
		events: [
			{ key: `${kind}.${event}`, practiceEvent: event, label, versionScheme: "CONTENT_DIGEST" },
		],
		onWork: [],
		roles: ["AUTHOR"],
	};
}
export const kinds = [
	option(
		hub,
		"github.pull_request",
		"pull request",
		"file",
		"Pull request opened",
		"opened",
		"change",
	),
	option(
		lab,
		"gitlab.merge_request",
		"merge request",
		"file",
		"Merge request opened",
		"opened",
		"change",
	),
	option(hub, "github.issue", "issue", "comment", "Issue opened", "opened", "issue"),
	option(lab, "gitlab.work_item", "issue", "comment", "Issue opened", "opened", "issue"),
	option(lab, "gitlab.approval", "review", "comment", "Review submitted", "submitted", "review"),
	option(slack, "slack.thread", "thread", "message", "Thread started", "started", "conversation"),
	option(
		outline,
		"outline.document",
		"document",
		"section",
		"Document published",
		"published",
		"document",
	),
	option(figma, "design.board", "board", "card", "Board shared", "shared", "design"),
	option(
		quill,
		"outline.document",
		"document",
		"section",
		"Document published",
		"published",
		"document",
	),
	option(
		quill,
		"quillroom.thread",
		"thread",
		"message",
		"Thread started",
		"started",
		"conversation",
	),
];
export const grammar = providerGrammar({ kinds }, [quillroom]);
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
	kind: "github.issue",
	title: "Saved stops disappear after a reload",
	nativeLabel: "#41",
	place: pull.place,
	state: { code: "OPEN", name: "Open" },
	url: "https://git.example.org/atlas/web/issues/41",
});
export const thread = ref({
	...slack,
	id: "4",
	kind: "slack.thread",
	title: "Where did the stops go?",
	path: "#maps",
	url: "https://chat.example.org/maps/p41",
});
export const notes = ref({
	...outline,
	id: "5",
	kind: "outline.document",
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
		kind: "gitlab.approval",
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
		kind: "quillroom.thread",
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
