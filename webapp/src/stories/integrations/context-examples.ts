import type {
	ContextEvent,
	ContextRelation,
	ContextWords,
	EventChange,
} from "@/domain/items/context/context";
import type { Visible } from "@/domain/items/item-reference";
import { openPull, merge } from "@/domain/items/token-fixtures";
import { context as figmaWords } from "@/integrations/figma/declaration/context";
import { context as githubWords } from "@/integrations/github/declaration/context";
import { context as gitlabWords } from "@/integrations/gitlab/declaration/context";
import { context as outlineWords } from "@/integrations/outline/declaration/context";
import { context as slackWords } from "@/integrations/slack/declaration/context";
import { issue, notes, thread } from "@/stories/integrations/examples";
import { exampleReference as ref } from "@/stories/integrations/test-data";
import { daysBefore, hoursBefore, minutesBefore } from "@/stories/story-clock";

// Story data only. The people and the work are invented.
// A native type follows the name in the API of its tool. Its key is not final:
// the server names it when it returns relations and events.

const words = new Map<string, ContextWords>([
	["GITHUB", githubWords],
	["GITLAB", gitlabWords],
	["SLACK", slackWords],
	["OUTLINE", outlineWords],
	["FIGMA", figmaWords],
]);
/** A story has the words of all five tools at hand. */
export const wordsFor = (provider: string) => words.get(provider);

interface Example {
	here: Visible;
	relations: ContextRelation[];
	events: ContextEvent[];
}

const provided = { fields: {}, origin: "PROVIDER" } as const;
const written = { fields: {}, origin: "TEXT" } as const;

function person(origin: Visible, id: string, title: string, nativeLabel?: string) {
	return ref({
		provider: origin.origin.provider,
		sourceKey: origin.origin.sourceKey,
		host: origin.origin.host,
		kind: "person",
		id,
		title,
		nativeLabel,
	});
}

function near(
	origin: Visible,
	details: Parameters<typeof ref>[0] | Omit<Parameters<typeof ref>[0], "provider">,
) {
	return ref({
		provider: origin.origin.provider,
		sourceKey: origin.origin.sourceKey,
		host: origin.origin.host,
		...details,
	});
}

function set(field: string, text: string): EventChange {
	return { field, new: { text } };
}
function turned(field: string, old: string, text: string): EventChange {
	return { field, old: { text: old }, new: { text } };
}

function history(here: Visible, rows: Omit<ContextEvent, "id" | "about">[]): ContextEvent[] {
	return rows.map((row, index) => ({
		id: String(rows.length - index),
		about: { reference: here },
		...row,
	}));
}

const moss = person(openPull, "moss-pier", "Moss Pier", "@moss-pier");
const dune = person(openPull, "dune-lark", "Dune Lark", "@dune-lark");
const jetty = person(openPull, "jetty-fern", "Jetty Fern", "@jetty-fern");
const tidekeeper = near(openPull, {
	kind: "person",
	id: "tidekeeper",
	title: "tidekeeper",
	nativeLabel: "@tidekeeper",
	traits: [{ code: "BOT", name: "Bot" }],
});
const maintainers = near(openPull, {
	kind: "team",
	id: "maintainers",
	title: "Maintainers",
	nativeLabel: "@atlas/maintainers",
});
const roadmap = near(openPull, {
	kind: "github.project",
	id: "project-4",
	noun: { one: "project", many: "projects" },
	title: "Atlas roadmap",
	url: "https://git.example.org/orgs/atlas/projects/4",
});
const release = near(openPull, {
	kind: "github.milestone",
	id: "milestone-7",
	noun: { one: "milestone", many: "milestones" },
	title: "Spring release",
	url: "https://git.example.org/atlas/web/milestone/7",
});
const labels = near(openPull, {
	kind: "github.pull_request",
	id: "change-21",
	title: "Label the stops",
	nativeLabel: "#21",
	place: openPull.place,
	state: { code: "OPEN", name: "Open" },
	url: "https://git.example.org/atlas/web/pull/21",
});
const offline = near(openPull, {
	kind: "github.issue",
	id: "issue-52",
	title: "Stops are lost offline",
	nativeLabel: "#52",
	place: openPull.place,
	state: { code: "OPEN", name: "Open" },
	url: "https://git.example.org/atlas/web/issues/52",
});

/** A pull request on GitHub: cross-reference, closing keyword, Project item, milestone, review request. */
export const github: Example = {
	here: openPull,
	relations: [
		{
			from: { reference: offline, part: { type: "comment", key: "issue:2417" } },
			type: "mentions",
			to: { reference: openPull },
			...written,
		},
		{ from: { reference: openPull }, type: "closes", to: { reference: issue }, ...provided },
		{ from: { reference: openPull }, type: "stacked_on", to: { reference: labels }, ...provided },
		{
			from: { reference: openPull },
			type: "planned_in",
			to: { reference: roadmap },
			fields: { status: "In review", iteration: "Sprint 12" },
			origin: "PROVIDER",
		},
		{
			from: { reference: openPull },
			type: "github.milestone",
			to: { reference: release },
			...provided,
		},
		{ from: { reference: moss }, type: "author_of", to: { reference: openPull }, ...provided },
		{ from: { reference: openPull }, type: "assigned_to", to: { reference: moss }, ...provided },
		{
			from: { reference: openPull },
			type: "requested_from",
			to: { reference: dune },
			fields: { state: "Approved" },
			origin: "PROVIDER",
		},
		{
			from: { reference: openPull },
			type: "requested_from",
			to: { reference: maintainers },
			fields: { state: "Awaiting review" },
			origin: "PROVIDER",
		},
		{
			from: { reference: jetty },
			type: "participates_in",
			to: { reference: openPull },
			...provided,
		},
		{
			from: { reference: tidekeeper },
			type: "participates_in",
			to: { reference: openPull },
			...provided,
		},
	],
	events: history(openPull, [
		{
			type: "review_submitted",
			time: minutesBefore(20),
			actor: dune,
			changes: [set("state", "Approved")],
		},
		{
			type: "github.project_v2_item_status_changed",
			time: hoursBefore(2),
			actor: moss,
			changes: [
				turned("status", "In progress", "In review"),
				turned("iteration", "Sprint 11", "Sprint 12"),
			],
		},
		{
			type: "github.head_ref_force_pushed",
			time: hoursBefore(3),
			actor: moss,
			changes: [turned("head", "4f2a9c1", "b81d07e")],
		},
		{
			type: "review_requested",
			time: hoursBefore(5),
			actor: moss,
			changes: [{ field: "reviewer", new: { reference: dune } }],
		},
		{
			type: "github.labeled",
			time: hoursBefore(5),
			actor: tidekeeper,
			changes: [set("label", "bug")],
		},
		{ type: "ready", time: hoursBefore(6), actor: moss, changes: [] },
		{
			type: "github.cross_referenced",
			time: hoursBefore(20),
			actor: jetty,
			changes: [{ field: "source", new: { reference: offline } }],
		},
		{ type: "opened", time: daysBefore(1), actor: moss, changes: [] },
	]),
};

const route = near(merge, {
	kind: "gitlab.work_item",
	id: "issue-7",
	title: "Route is lost after a reload",
	nativeLabel: "#7",
	place: merge.place,
	state: { code: "OPEN", name: "Open" },
	url: "https://code.example.org/atlas/web/-/issues/7",
});
function labIssue(iid: number, title: string, state: "Open" | "Closed" = "Open") {
	return near(merge, {
		kind: "gitlab.work_item",
		id: `issue-${iid}`,
		title,
		nativeLabel: `#${iid}`,
		place: merge.place,
		state: { code: state.toUpperCase(), name: state },
		url: `https://code.example.org/atlas/web/-/issues/${iid}`,
	});
}
const epic = near(merge, {
	kind: "gitlab.epic",
	id: "epic-3",
	noun: { one: "epic", many: "epics" },
	title: "Offline routes",
	nativeLabel: "&3",
	url: "https://code.example.org/groups/atlas/-/epics/3",
});
const milestone = near(merge, {
	kind: "gitlab.milestone",
	id: "milestone-17-2",
	noun: { one: "milestone", many: "milestones" },
	title: "17.2",
	nativeLabel: "%17.2",
	url: "https://code.example.org/atlas/web/-/milestones/4",
});
const iteration = near(merge, {
	kind: "gitlab.iteration",
	id: "iteration-31",
	noun: { one: "iteration", many: "iterations" },
	title: "3 – 16 March",
	url: "https://code.example.org/groups/atlas/-/iterations/31",
});
const ines = person(merge, "ines", "Ines Vale", "@ines.vale");
const sol = person(merge, "sol", "Sol Marek", "@smarek");
const kit = person(merge, "kit", "Kit Oyelaran", "@kit");

/** An issue on GitLab: parent epic, linked items, closing merge request, milestone, iteration. */
export const gitlab: Example = {
	here: route,
	relations: [
		{ from: { reference: route }, type: "child_of", to: { reference: epic }, ...provided },
		{ from: { reference: merge }, type: "closes", to: { reference: route }, ...provided },
		{
			from: { reference: route },
			type: "blocks",
			to: { reference: labIssue(9, "Show the route on the lock screen") },
			...provided,
		},
		{
			from: { reference: labIssue(4, "Store the route on the device", "Closed") },
			type: "blocks",
			to: { reference: route },
			...provided,
		},
		{
			from: { reference: route },
			type: "related_to",
			to: { reference: labIssue(12, "Route colours differ between views") },
			...provided,
		},
		{
			from: { reference: route },
			type: "gitlab.milestone",
			to: { reference: milestone },
			...provided,
		},
		{
			from: { reference: route },
			type: "gitlab.iteration",
			to: { reference: iteration },
			...provided,
		},
		{ from: { reference: ines }, type: "author_of", to: { reference: route }, ...provided },
		{ from: { reference: route }, type: "assigned_to", to: { reference: sol }, ...provided },
		{ from: { reference: route }, type: "assigned_to", to: { reference: kit }, ...provided },
		{ from: { reference: kit }, type: "participates_in", to: { reference: route }, ...provided },
	],
	events: history(route, [
		{
			type: "gitlab.weight_changed",
			time: minutesBefore(40),
			actor: sol,
			changes: [turned("weight", "2", "3")],
		},
		{
			type: "gitlab.iteration_changed",
			time: hoursBefore(3),
			actor: ines,
			changes: [{ field: "iteration", new: { reference: iteration } }],
		},
		{
			type: "gitlab.milestone_changed",
			time: hoursBefore(3),
			actor: ines,
			changes: [{ field: "milestone", new: { reference: milestone } }],
		},
		{
			type: "gitlab.label_added",
			time: hoursBefore(4),
			actor: sol,
			changes: [set("label", "workflow::in dev")],
		},
		{ type: "comment_added", time: hoursBefore(26), actor: kit, changes: [] },
		{ type: "opened", time: daysBefore(2), actor: ines, changes: [] },
	]),
};

const maps = near(thread, {
	kind: "chat.channel",
	id: "C-maps",
	title: "maps",
	nativeLabel: "#maps",
	url: "https://chat.example.org/maps",
});
const support = near(thread, {
	kind: "slack.thread",
	id: "thread-support",
	title: "Two riders report missing stops",
	path: "#support",
	url: "https://chat.example.org/support/p77",
});
const iza = person(thread, "U-iza", "Iza Mora");
const teo = person(thread, "U-teo", "Teo Bell");
const nori = person(thread, "U-nori", "Nori West");
const switchyard = near(thread, {
	kind: "person",
	id: "B-switchyard",
	title: "Switchyard",
	traits: [{ code: "APP", name: "App" }],
});

/** A thread in Slack: its channel, a reply also sent to the channel, a shared message, a link in a message. */
export const slack: Example = {
	here: thread,
	relations: [
		{ from: { reference: thread }, type: "contained_in", to: { reference: maps }, ...provided },
		{
			from: { reference: thread, part: { type: "comment", key: "1710150412.000300" } },
			type: "slack.thread_broadcast",
			to: { reference: maps },
			...provided,
		},
		{
			from: { reference: support, part: { type: "comment", key: "1710153000.000900" } },
			type: "quotes",
			to: { reference: thread, part: { type: "comment", key: "1710150000.000100" } },
			...provided,
		},
		{
			from: { reference: thread, part: { type: "comment", key: "1710150900.000500" } },
			type: "mentions",
			to: { reference: issue },
			...written,
		},
		{ from: { reference: iza }, type: "author_of", to: { reference: thread }, ...provided },
		{ from: { reference: teo }, type: "participates_in", to: { reference: thread }, ...provided },
		{ from: { reference: nori }, type: "participates_in", to: { reference: thread }, ...provided },
		{
			from: { reference: switchyard },
			type: "participates_in",
			to: { reference: thread },
			...provided,
		},
	],
	events: history(thread, [
		{ type: "settled", time: minutesBefore(10), changes: [] },
		{
			type: "reaction_added",
			time: minutesBefore(50),
			actor: nori,
			changes: [set("reaction", "eyes")],
		},
		{ type: "slack.thread_broadcast", time: hoursBefore(1), actor: teo, changes: [] },
		{ type: "comment_edited", time: hoursBefore(2), actor: iza, changes: [] },
		{ type: "comment_added", time: hoursBefore(2), actor: teo, changes: [] },
		{ type: "opened", time: hoursBefore(3), actor: iza, changes: [] },
	]),
};

const fieldNotes = near(notes, {
	kind: "docs.collection",
	id: "collection-field",
	title: "Field notes",
	url: "https://notes.example.org/collection/field-notes",
});
const drafts = near(notes, {
	kind: "docs.collection",
	id: "collection-drafts",
	title: "Drafts",
	url: "https://notes.example.org/collection/drafts",
});
function page(id: string, title: string) {
	return near(notes, {
		kind: "outline.document",
		id,
		title,
		path: "Field notes",
		url: `https://notes.example.org/doc/${id}`,
	});
}
const ada = person(notes, "ada", "Ada Quist");
const ben = person(notes, "ben", "Ben Harrow");
const cleo = person(notes, "cleo", "Cleo Marsh");

/** A document in Outline: its collection, the document above it, a nested document, a backlink. */
export const outline: Example = {
	here: notes,
	relations: [
		{
			from: { reference: notes },
			type: "contained_in",
			to: { reference: fieldNotes },
			...provided,
		},
		{
			from: { reference: notes },
			type: "child_of",
			to: { reference: page("routes", "Routes") },
			...provided,
		},
		{
			from: { reference: page("ferry", "Ferry timetable") },
			type: "child_of",
			to: { reference: notes },
			...provided,
		},
		{
			from: { reference: page("harbour", "Harbour handbook") },
			type: "mentions",
			to: { reference: notes },
			...provided,
		},
		{ from: { reference: notes }, type: "mentions", to: { reference: openPull }, ...written },
		{ from: { reference: ada }, type: "author_of", to: { reference: notes }, ...provided },
		{ from: { reference: notes }, type: "outline.updated_by", to: { reference: ben }, ...provided },
		{ from: { reference: ben }, type: "participates_in", to: { reference: notes }, ...provided },
		{ from: { reference: cleo }, type: "participates_in", to: { reference: notes }, ...provided },
	],
	events: history(notes, [
		{ type: "new_version", time: minutesBefore(25), actor: ben, changes: [] },
		{ type: "thread_resolved", time: hoursBefore(2), actor: ada, changes: [] },
		{ type: "comment_added", time: hoursBefore(4), actor: cleo, changes: [] },
		{
			type: "outline.documents.add_user",
			time: hoursBefore(30),
			actor: ada,
			changes: [{ field: "person", new: { reference: cleo } }, set("permission", "Can edit")],
		},
		{
			type: "outline.documents.move",
			time: daysBefore(2),
			actor: ada,
			changes: [
				{ field: "collection", old: { reference: drafts }, new: { reference: fieldNotes } },
			],
		},
		{ type: "opened", time: daysBefore(3), actor: ada, changes: [] },
	]),
};

const figmaOrigin = { provider: "FIGMA", host: "design.example.org" };
const trail = ref({
	...figmaOrigin,
	kind: "figma.file",
	id: "file-trail",
	noun: { one: "file", many: "files" },
	title: "Trail app",
	url: "https://design.example.org/design/trail",
});
const mobile = near(trail, {
	kind: "figma.project",
	id: "project-mobile",
	noun: { one: "project", many: "projects" },
	title: "Mobile",
	url: "https://design.example.org/files/project/mobile",
});
const branch = near(trail, {
	kind: "figma.file",
	id: "file-trail-stops",
	noun: { one: "branch", many: "branches" },
	title: "Saved stops",
	url: "https://design.example.org/design/trail/branch/stops",
});
const library = near(trail, {
	kind: "figma.file",
	id: "file-library",
	noun: { one: "library", many: "libraries" },
	title: "Trail library",
	url: "https://design.example.org/design/library",
});
const rhea = person(trail, "rhea", "Rhea Lindqvist");
const omar = person(trail, "omar", "Omar Vance");

/** A design file in Figma: its project, a branch, a library component, a dev resource on a layer. */
export const figma: Example = {
	here: trail,
	relations: [
		{ from: { reference: trail }, type: "contained_in", to: { reference: mobile }, ...provided },
		{ from: { reference: branch }, type: "figma.branch_of", to: { reference: trail }, ...provided },
		{
			from: { reference: trail, part: { type: "node", key: "12:48" } },
			type: "figma.instance_of",
			to: { reference: library, part: { type: "node", key: "3:7" } },
			...provided,
		},
		{
			from: { reference: trail, part: { type: "node", key: "12:48" } },
			type: "figma.dev_resource",
			to: { reference: openPull },
			...provided,
		},
		{
			from: { reference: thread, part: { type: "comment", key: "1710150900.000500" } },
			type: "mentions",
			to: { reference: trail },
			...written,
		},
		{ from: { reference: rhea }, type: "author_of", to: { reference: trail }, ...provided },
		{ from: { reference: omar }, type: "participates_in", to: { reference: trail }, ...provided },
	],
	events: [
		...history(trail, [
			{
				type: "new_version",
				time: minutesBefore(35),
				actor: rhea,
				changes: [set("name", "Saved stops v3")],
			},
			{
				type: "figma.dev_mode_status_update",
				time: hoursBefore(1),
				actor: rhea,
				changes: [set("layer", "Stop card"), set("status", "Ready for dev")],
			},
			{
				type: "figma.branch_merged",
				time: hoursBefore(2),
				actor: rhea,
				changes: [{ field: "branch", new: { reference: branch } }],
			},
		]),
		{
			id: "comment-118",
			type: "comment_added",
			time: hoursBefore(5),
			about: { reference: trail, part: { type: "comment", key: "118" } },
			actor: omar,
			changes: [set("layer", "Stop card")],
		},
	],
};
