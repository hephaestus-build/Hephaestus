import type { AccountRef, ProviderOrigin, VisibleReference } from "@/api/types.gen";
import { isVisibleReference } from "@/lib/item-reference";

import { personReference, placeIdsUnder, placeReference } from "./world-api";
import {
	DAY,
	need,
	TOOLS,
	type Tool,
	type World,
	type WorldPerson,
	type WorldPlace,
} from "./world-types";

/**
 * The places and people of the world in the shape of the People reads. The generated API of this
 * branch does not have those reads yet, so their types stand here under the names of the contract.
 * When the generated types arrive, import them and delete these declarations.
 */
export interface Words {
	one: string;
	many: string;
}
export interface Coverage {
	complete: boolean;
	gapFrom?: Date;
	lastReadAt?: Date;
	since?: Date;
}
export interface WorkPlace {
	connections: ProviderOrigin[];
	coverage?: Coverage;
	key: string;
	kind?: string;
	parentKey?: string;
	peopleVisible: boolean;
	reference: VisibleReference;
}
export interface PlaceRole {
	code: string;
	name: string;
}
export interface PlaceKind {
	code: string;
	name: Words;
	roles: PlaceRole[];
	within: string[];
}
export interface ActivityWord {
	code: string;
	counted: Words;
	did: string;
	itemKinds: string[];
	measure: string;
}
export interface PlaceTool {
	activities: ActivityWord[];
	placeKinds: PlaceKind[];
	provider: string;
}
export interface Places {
	places: WorkPlace[];
	tools: PlaceTool[];
}
export type PlaceReaderMembershipOrigin = "DIRECT" | "INHERITED" | "INVITED";
export interface PersonPlace {
	expiresAt?: Date;
	grantedBy?: string;
	origin?: PlaceReaderMembershipOrigin;
	placeKey: string;
	role?: string;
}
export interface PersonAccount {
	automated: boolean;
	key: string;
	places: PersonPlace[];
	reference: VisibleReference;
}
export interface Person {
	accounts: PersonAccount[];
	key: string;
	member?: AccountRef;
}

const role = (code: string, name: string): PlaceRole => ({ code, name });
const GITHUB_REPOSITORY_ROLES = [
	role("ADMIN", "Admin"),
	role("MAINTAIN", "Maintain"),
	role("WRITE", "Write"),
	role("TRIAGE", "Triage"),
	role("READ", "Read"),
];
const GITLAB_ROLES = [
	role("OWNER", "Owner"),
	role("MAINTAINER", "Maintainer"),
	role("DEVELOPER", "Developer"),
	role("REPORTER", "Reporter"),
	role("GUEST", "Guest"),
];
const OUTLINE_ROLES = [
	role("ADMIN", "Manage"),
	role("EDITOR", "Can edit"),
	role("VIEWER", "View only"),
];
const FIGMA_ROLES = [
	role("OWNER", "Owner"),
	role("EDITOR", "Can edit"),
	role("VIEWER", "Can view"),
];
const word = (
	code: string,
	did: string,
	one: string,
	many: string,
	itemKinds: string[],
): ActivityWord => ({ code, did, counted: { one, many }, itemKinds, measure: "COUNT" });

/** The words of each tool for its places, roles and actions. */
const PLACE_TOOLS: PlaceTool[] = [
	{
		provider: "GITHUB",
		placeKinds: [
			{
				code: "scm.organization",
				name: { one: "organization", many: "organizations" },
				roles: [role("OWNER", "Owner"), role("MEMBER", "Member")],
				within: [],
			},
			{
				code: "scm.team",
				name: { one: "team", many: "teams" },
				roles: [role("MAINTAINER", "Maintainer"), role("MEMBER", "Member")],
				within: ["scm.organization", "scm.team"],
			},
			{
				code: "scm.repository",
				name: { one: "repository", many: "repositories" },
				roles: GITHUB_REPOSITORY_ROLES,
				within: ["scm.organization"],
			},
		],
		activities: [
			word("PULL_REQUEST_OPENED", "opened", "pull request opened", "pull requests opened", [
				"scm.pull_request",
			]),
			word("PULL_REQUEST_MERGED", "merged", "pull request merged", "pull requests merged", [
				"scm.pull_request",
			]),
			word("REVIEW_APPROVED", "approved", "approval", "approvals", ["scm.pull_request"]),
			word("REVIEW_CHANGES_REQUESTED", "requested changes", "change request", "change requests", [
				"scm.pull_request",
			]),
			word("COMMENTED", "commented", "comment", "comments", ["scm.pull_request", "scm.issue"]),
			word("ISSUE_OPENED", "opened", "issue opened", "issues opened", ["scm.issue"]),
		],
	},
	{
		provider: "GITLAB",
		placeKinds: [
			{
				code: "scm.group",
				name: { one: "group", many: "groups" },
				roles: GITLAB_ROLES,
				within: ["scm.group"],
			},
			{
				code: "scm.repository",
				name: { one: "project", many: "projects" },
				roles: GITLAB_ROLES,
				within: ["scm.group"],
			},
		],
		activities: [
			word("PULL_REQUEST_OPENED", "opened", "merge request opened", "merge requests opened", [
				"scm.pull_request",
			]),
			word("PULL_REQUEST_MERGED", "merged", "merge request merged", "merge requests merged", [
				"scm.pull_request",
			]),
			word("REVIEW_APPROVED", "approved", "approval", "approvals", ["scm.pull_request"]),
			word("COMMENTED", "commented", "comment", "comments", ["scm.pull_request", "scm.issue"]),
			word("ISSUE_OPENED", "opened", "issue opened", "issues opened", ["scm.issue"]),
		],
	},
	{
		provider: "SLACK",
		placeKinds: [
			{
				code: "chat.workspace",
				name: { one: "workspace", many: "workspaces" },
				roles: [
					role("OWNER", "Workspace Owner"),
					role("ADMIN", "Workspace Admin"),
					role("MEMBER", "Member"),
					role("GUEST", "Guest"),
				],
				within: [],
			},
			{
				code: "chat.channel",
				name: { one: "channel", many: "channels" },
				roles: [role("MEMBER", "Member")],
				within: ["chat.workspace"],
			},
		],
		activities: [
			word("CREATED", "started", "thread started", "threads started", ["chat.thread"]),
			word("REPLIED", "replied", "reply", "replies", ["chat.thread"]),
		],
	},
	{
		provider: "OUTLINE",
		placeKinds: [
			{
				code: "docs.collection",
				name: { one: "collection", many: "collections" },
				roles: OUTLINE_ROLES,
				within: ["docs.collection"],
			},
		],
		activities: [
			word("CREATED", "created", "document created", "documents created", ["docs.document"]),
			word("REVISED", "revised", "revision", "revisions", ["docs.document"]),
			word("PUBLISHED", "published", "document published", "documents published", [
				"docs.document",
			]),
			word("COMMENTED", "commented", "comment", "comments", ["docs.document"]),
		],
	},
	{
		provider: "FIGMA",
		placeKinds: [
			{ code: "design.team", name: { one: "team", many: "teams" }, roles: FIGMA_ROLES, within: [] },
			{
				code: "design.project",
				name: { one: "project", many: "projects" },
				roles: FIGMA_ROLES,
				within: ["design.team"],
			},
		],
		activities: [
			word("SUBMITTED", "submitted", "board submitted", "boards submitted", ["design.board"]),
		],
	},
];

interface Grant extends PersonPlace {
	/** The places below get the same role as inherited. */
	spreads?: boolean;
}
const grant = (placeKey: string, code: string, rest: Partial<Grant> = {}): Grant => ({
	placeKey,
	role: code,
	origin: "DIRECT",
	...rest,
});
const places = (world: World, test: (place: WorldPlace) => boolean) =>
	world.places.filter((place) => place.readable && test(place));
const leads = (person: WorldPerson) => person.role === "maintainer";

/** Organizations for members, teams, and the repositories that a team reaches. People from outside have no place. */
function gitHubGrants(world: World, person: WorldPerson): Grant[] {
	if (person.outside || person.kind !== "PERSON") {
		// One contributor from outside was invited to the documentation and has not answered yet.
		return person.id === world.cast.outsider
			? [
					grant("gh:a/tidewater-docs", "WRITE", {
						origin: "INVITED",
						grantedBy: "ilse-brandvold",
						expiresAt: new Date(world.now.getTime() + 5 * DAY),
					}),
				]
			: [];
	}
	const teams = places(
		world,
		(place) => place.kind === "scm.team" && place.memberIds.includes(person.id),
	);
	const organizations = new Set(["gh:a", ...teams.map((team) => team.id.split("@")[0] ?? "gh:a")]);
	const reached = new Set(teams.flatMap((team) => team.repositoryIds));
	return [
		...[...organizations].map((id) => grant(id, leads(person) ? "OWNER" : "MEMBER")),
		...teams.map((team) => grant(team.id, leads(person) ? "MAINTAINER" : "MEMBER")),
		...[...reached].map((id) =>
			grant(id, leads(person) ? "ADMIN" : "WRITE", { origin: "INHERITED" }),
		),
	];
}

/** Tutors own the course group, a student develops in the team's project, one helps another team for two weeks. */
function gitLabGrants(world: World, person: WorldPerson): Grant[] {
	if (person.role === "tutor") {
		return [grant("gl:course", "OWNER", { spreads: true })];
	}
	if (person.teamPlaceId === undefined) {
		return leads(person) ? [grant("gl:course", "REPORTER", { spreads: true })] : [];
	}
	const team = need(
		world.places.find((place) => place.id === person.teamPlaceId),
		"team project",
	);
	const own = [
		grant("gl:course/ws26", "GUEST"),
		grant(team.id, team.memberIds[0] === person.id ? "MAINTAINER" : "DEVELOPER"),
	];
	const other = world.places.find((place) => place.id === world.picks.quietTeam);
	if (person.id !== world.cast.student || other === undefined || other.id === team.id) {
		return own;
	}
	return [
		...own,
		grant(other.id, "DEVELOPER", {
			origin: "INVITED",
			grantedBy: "hvla",
			expiresAt: new Date(world.now.getTime() + 14 * DAY),
		}),
	];
}

const CHANNELS: Record<string, (person: WorldPerson) => boolean> = {
	"sl:general": (person) => !person.outside,
	"sl:dev-core": (person) => person.role === "maintainer" || person.role === "core",
	"sl:dev-ui": (person) => person.role === "core" || person.role === "regular",
	"sl:help": () => true,
	"sl:releases": (person) => person.role === "maintainer" || person.role === "automation",
	"sl:incidents": (person) =>
		person.role === "maintainer" || person.role === "core" || person.role === "bot",
	"sl:course-ws26": (person) => person.role === "tutor" || person.role === "student",
	"sl:random": (person) => person.role === "regular" || person.role === "core",
	"sl:ci-alerts": (person) => person.role === "maintainer" || person.role === "bot",
};

function slackRole(world: World, person: WorldPerson): string {
	if (person.id === world.cast.maintainer) {
		return "OWNER";
	}
	if (leads(person)) {
		return "ADMIN";
	}
	return person.outside ? "GUEST" : "MEMBER";
}

function slackGrants(world: World, person: WorldPerson): Grant[] {
	const channels = places(world, (place) => CHANNELS[place.id]?.(person) === true);
	return [
		grant("sl:ws", slackRole(world, person)),
		...channels.map((channel) => grant(channel.id, "MEMBER")),
	];
}

function outlineGrants(world: World, person: WorldPerson): Grant[] {
	const course = person.role === "tutor";
	const code = leads(person) ? "ADMIN" : "EDITOR";
	return places(
		world,
		(place) =>
			place.tool === "OUTLINE" &&
			place.parentId === undefined &&
			(place.id === "ol:course") === course,
	).map((place) =>
		grant(place.id, place.id === "ol:releases" && !leads(person) ? "VIEWER" : code, {
			spreads: true,
		}),
	);
}

function figmaGrants(person: WorldPerson): Grant[] {
	const onlyHere = Object.keys(person.handles).length <= 2;
	if (onlyHere) {
		return [grant("fg:team", "OWNER", { spreads: true })];
	}
	return [
		grant("fg:team", leads(person) || person.role === "core" ? "EDITOR" : "VIEWER", {
			spreads: true,
		}),
	];
}

const GRANTS: Record<Tool, (world: World, person: WorldPerson) => Grant[]> = {
	GITHUB: gitHubGrants,
	GITLAB: gitLabGrants,
	SLACK: slackGrants,
	OUTLINE: outlineGrants,
	FIGMA: (_world, person) => figmaGrants(person),
};

/** The places of one account: only places that the reader may open, each once, a direct role first. */
function placesOf(world: World, person: WorldPerson, tool: Tool): PersonPlace[] {
	const readable = new Set(world.places.filter((place) => place.readable).map((place) => place.id));
	const found = new Map<string, PersonPlace>();
	for (const { spreads, ...direct } of GRANTS[tool](world, person)) {
		if (readable.has(direct.placeKey)) {
			found.set(direct.placeKey, direct);
		}
		const below =
			spreads === true
				? [...placeIdsUnder(world, direct.placeKey)].filter((id) => id !== direct.placeKey)
				: [];
		for (const placeKey of below.filter((id) => readable.has(id) && !found.has(id))) {
			found.set(placeKey, { placeKey, role: direct.role, origin: "INHERITED" });
		}
	}
	return [...found.values()];
}

const HAS_ACCOUNT = new Set(["maintainer", "core", "regular", "tutor"]);

/** The Hephaestus account of a person. Newcomers, visitors and a third of the students have none. */
function memberOf(person: WorldPerson, accounts: PersonAccount[]): AccountRef | undefined {
	const joined = HAS_ACCOUNT.has(person.role) || (person.role === "student" && person.id % 3 !== 0);
	if (!joined) {
		return undefined;
	}
	return {
		id: String(person.id),
		displayName: person.name,
		avatarUrl: accounts[0]?.reference.avatarUrl,
		identities: accounts.map((account) => ({ reference: account.reference })),
		status: "ACTIVE",
	};
}

function workPlace(world: World, place: WorldPlace): WorkPlace | undefined {
	const reference = placeReference(place);
	if (!isVisibleReference(reference)) {
		return undefined;
	}
	// One repository was read with a gap, and one tool does not say who is in a place.
	const gap = place.id === "gh:b/harbor-plugins";
	return {
		key: place.id,
		kind: place.kind,
		parentKey: place.parentId,
		connections: [reference.origin],
		peopleVisible: place.tool !== "FIGMA" || place.kind === "design.team",
		reference,
		coverage: {
			complete: !gap,
			since: world.from,
			lastReadAt: new Date(world.now.getTime() - 7 * 60_000),
			gapFrom: gap ? need(world.weekStarts[19], "week") : undefined,
		},
	};
}

/** Places and people with the same keys: a `placeKey` of an account is the `key` of a place here. */
export function selectPeople(world: World): { places: Places; people: Person[] } {
	const people = world.people.map((person) => {
		const accounts = TOOLS.filter((tool) => person.handles[tool] !== undefined).map((tool) => ({
			key: `${tool}:${person.handles[tool] ?? ""}`,
			automated: person.kind !== "PERSON",
			places: placesOf(world, person, tool),
			reference: personReference(person, tool),
		}));
		return { key: `p${person.id}`, accounts, member: memberOf(person, accounts) };
	});
	return {
		places: {
			places: world.places
				.map((place) => workPlace(world, place))
				.filter((place) => place !== undefined),
			tools: PLACE_TOOLS,
		},
		people,
	};
}
