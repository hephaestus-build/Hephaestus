import type { ProviderReference, Visible } from "@/domain/items/item-reference";
import type { NumberedRef, RefFacts } from "./ladder";

const hub = { provider: "GITHUB", name: "GitHub", sourceKey: "atlas", host: "git.example.org" };
const lab = { provider: "GITLAB", name: "GitLab", sourceKey: "routes", host: "code.example.org" };
const labMirror = { ...lab, sourceKey: "fieldwork", host: "research.example.org" };
const web = {
	availability: "AVAILABLE",
	id: "web",
	origin: hub,
	kind: "github.repository",
	noun: { one: "repository", many: "repositories" },
	nativeLabel: "atlas/web",
} satisfies Visible;

export const pull = {
	availability: "AVAILABLE",
	id: "change-18",
	kind: "github.pull_request",
	origin: hub,
	noun: { one: "pull request", many: "pull requests" },
	title: "Save the last stop",
	nativeLabel: "#18",
	place: web,
	url: "https://git.example.org/atlas/web/pull/18",
	state: { code: "MERGED", name: "Merged" },
} satisfies NumberedRef;

export const openPull = { ...pull, state: { code: "OPEN", name: "Open" } } satisfies NumberedRef;

export const merge = {
	...pull,
	origin: lab,
	kind: "gitlab.merge_request",
	noun: { one: "merge request", many: "merge requests" },
	place: {
		...web,
		origin: lab,
		kind: "gitlab.project",
		noun: { one: "project", many: "projects" },
	},
	title: "Keep the route after a reload",
	nativeLabel: "!18",
	url: "https://code.example.org/atlas/web/-/merge_requests/18",
	state: { code: "OPEN", name: "Open" },
} satisfies NumberedRef;

export const mirror = {
	...merge,
	origin: labMirror,
	place: { ...merge.place, origin: labMirror },
	url: "https://research.example.org/atlas/web/-/merge_requests/18",
} satisfies NumberedRef;

export const apiPull = {
	...pull,
	id: "change-api",
	place: { ...web, id: "api", nativeLabel: "atlas/api" },
	url: "https://git.example.org/atlas/api/pull/18",
	title: "Restore stops on sign-in",
} satisfies NumberedRef;

export const related = [
	pull,
	{
		...pull,
		id: "change-21",
		nativeLabel: "#21",
		title: "Label the stops",
		url: "https://git.example.org/atlas/web/pull/21",
	},
	{
		...pull,
		id: "change-25",
		nativeLabel: "#25",
		title: "Number the stops",
		url: "https://git.example.org/atlas/web/pull/25",
	},
	apiPull,
] satisfies NumberedRef[];

export const sam = {
	availability: "AVAILABLE",
	kind: "person",
	id: "reviewer",
	origin: lab,
	title: "Sam",
	noun: { one: "person", many: "people" },
} satisfies Visible;

export const people = [
	{ ...sam, id: "ari", title: "Ari Rowan", nativeLabel: "@ari-r" },
	{ ...sam, id: "ari2", title: "Ari Rowan", nativeLabel: "@arowan" },
	{ ...sam, id: "jo", title: "Jo Kim", nativeLabel: "@jo" },
	{ ...sam, id: "kit", title: "Kit Li", nativeLabel: "@kit" },
	sam,
] satisfies Visible[];

export const check = {
	availability: "AVAILABLE",
	id: "layout",
	origin: hub,
	kind: "scm.check",
	noun: { one: "check", many: "checks" },
	title: "Phone layout",
	state: { code: "SUCCESS", name: "Passed" },
} satisfies Visible;

export const pendingCheck = {
	...check,
	state: { code: "PENDING", name: "Pending" },
} satisfies Visible;

export const articleRef = {
	availability: "AVAILABLE",
	id: "page-375",
	origin: {
		provider: "QUILLROOM",
		name: "Quillroom",
		sourceKey: "river",
		host: "seminar.example.org",
	},
	kind: "outline.document",
	noun: { one: "document", many: "documents" },
	title: "Whose names appear on a map?",
	path: "Field notes / Interviews",
	url: "https://seminar.example.org/readings/names",
	state: { code: "PEER_EDIT", name: "Open to edits" },
} satisfies ProviderReference;

export const unavailable = { availability: "UNAVAILABLE" } satisfies ProviderReference;
export const facts = {
	people: [{ role: { code: "REVIEWER", name: "Reviewer" }, person: { ...sam, origin: hub } }],
	checks: [check],
	labels: [
		{
			...check,
			id: "map",
			title: "Map",
			kind: "scm.label",
			noun: { one: "label", many: "labels" },
			state: undefined,
		},
	],
	evidence: {
		kind: "diff",
		location: "src/route.ts · Line 17",
		text: "+ return route.stops.at(-1)",
	},
} satisfies RefFacts;
