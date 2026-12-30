import type {
	AccountRef,
	ActivityWord,
	Person,
	PersonAccount,
	PersonPlace,
	PlaceKind,
	PlaceRole,
	Tool as WorkspaceTool,
	WorkPlace,
} from "@/api/types.gen";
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

const role = (code: string, name: string): PlaceRole => ({ code, name });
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
const word = (
	code: string,
	did: string,
	one: string,
	many: string,
	itemKinds: string[],
): ActivityWord => ({
	code,
	did,
	counted: { one, many },
	itemKinds,
	measure: "COUNT",
});
const kind = (
	code: string,
	one: string,
	many: string,
	within: string[],
	roles: PlaceRole[] = [],
): PlaceKind => ({
	code,
	name: { one, many },
	roles,
	within,
});

/**
 * The words of each tool for its places, roles and actions. The place kind codes are those of the
 * server's manifests. A kind without roles does not say who is in it.
 */
const PLACE_TOOLS: Omit<WorkspaceTool, "connected" | "workKinds">[] = [
	{
		key: "GITHUB",
		name: "GitHub",
		placeKinds: [
			kind(
				"ORGANIZATION",
				"organization",
				"organizations",
				[],
				[role("ADMIN", "Owner"), role("MEMBER", "Member")],
			),
			kind(
				"TEAM",
				"team",
				"teams",
				["ORGANIZATION", "TEAM"],
				[role("MAINTAINER", "Maintainer"), role("MEMBER", "Member")],
			),
			kind("REPOSITORY", "repository", "repositories", ["ORGANIZATION"]),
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
		key: "GITLAB",
		name: "GitLab",
		placeKinds: [
			kind("GROUP", "group", "groups", [], GITLAB_ROLES),
			kind("SUBGROUP", "subgroup", "subgroups", ["GROUP", "SUBGROUP"], GITLAB_ROLES),
			kind("PROJECT", "project", "projects", ["GROUP", "SUBGROUP"]),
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
		key: "SLACK",
		name: "Slack",
		placeKinds: [
			kind(
				"WORKSPACE",
				"workspace",
				"workspaces",
				[],
				[
					role("OWNER", "Workspace Owner"),
					role("ADMIN", "Workspace Admin"),
					role("MEMBER", "Member"),
					role("GUEST", "Guest"),
				],
			),
			kind("CHANNEL", "channel", "channels", ["WORKSPACE"], [role("MEMBER", "Member")]),
		],
		activities: [
			word("CREATED", "started", "thread started", "threads started", ["chat.thread"]),
			word("REPLIED", "replied", "reply", "replies", ["chat.thread"]),
		],
	},
	{
		key: "OUTLINE",
		name: "Outline",
		placeKinds: [
			kind(
				"WORKSPACE",
				"workspace",
				"workspaces",
				[],
				[role("ADMIN", "Admin"), role("MEMBER", "Member"), role("VIEWER", "Viewer")],
			),
			kind("COLLECTION", "collection", "collections", ["WORKSPACE", "COLLECTION"], OUTLINE_ROLES),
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
		key: "FIGMA",
		name: "Figma",
		// The manifest of Figma names no place kinds: its places have no kind and show no people.
		placeKinds: [],
		activities: [
			word("SUBMITTED", "submitted", "board submitted", "boards submitted", ["design.board"]),
		],
	},
];

const KIND_CODES: Record<string, string> = {
	"scm.organization": "ORGANIZATION",
	"scm.team": "TEAM",
	"chat.workspace": "WORKSPACE",
	"chat.channel": "CHANNEL",
	"docs.collection": "COLLECTION",
};

/** The code of the place kind in the manifest of its tool. `reference.kind` keeps the kind of the reference. */
function kindCode(place: WorldPlace): string | undefined {
	if (place.kind === "scm.group") {
		return place.parentId === undefined ? "GROUP" : "SUBGROUP";
	}
	if (place.kind === "scm.repository") {
		return place.tool === "GITLAB" ? "PROJECT" : "REPOSITORY";
	}
	return KIND_CODES[place.kind];
}

/** Whether the tool says who is in the place: not for a repository, a project, or anything in Figma. */
function showsPeople(place: WorldPlace): boolean {
	const tool = PLACE_TOOLS.find((entry) => entry.key === place.tool);
	const code = kindCode(place);
	return (tool?.placeKinds.find((entry) => entry.code === code)?.roles.length ?? 0) > 0;
}

interface Grant extends PersonPlace {
	/** The places below get the same role as inherited from this place. */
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

/** Organizations and teams. A member of a team below another team has the upper one through it. */
function gitHubGrants(world: World, person: WorldPerson): Grant[] {
	if (person.outside || person.kind !== "PERSON") {
		// One contributor from outside was invited to the organization and has not answered yet.
		return person.id === world.cast.outsider
			? [
					grant("gh:a", "MEMBER", {
						origin: "INVITED",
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
	const direct = new Set(teams.map((team) => team.id));
	const through = teams.filter(
		(team) =>
			team.parentId !== undefined && team.parentId.includes("@") && !direct.has(team.parentId),
	);
	return [
		...[...organizations].map((id) => grant(id, leads(person) ? "ADMIN" : "MEMBER")),
		...teams.map((team) => grant(team.id, leads(person) ? "MAINTAINER" : "MEMBER")),
		...through.map((team) =>
			grant(team.parentId ?? "", "MEMBER", { origin: "INHERITED", grantedBy: team.id }),
		),
	];
}

/** Tutors own the course group. Students develop in the group of the teams, one of them is still invited. */
function gitLabGrants(world: World, person: WorldPerson): Grant[] {
	if (person.role === "tutor") {
		return [grant("gl:course", "OWNER", { spreads: true })];
	}
	if (person.teamPlaceId === undefined) {
		return leads(person) ? [grant("gl:course", "REPORTER", { spreads: true })] : [];
	}
	if (person.id === world.cast.student) {
		return [
			grant("gl:course/ws26/teams", "DEVELOPER", {
				origin: "INVITED",
				expiresAt: new Date(world.now.getTime() + 14 * DAY),
			}),
		];
	}
	return [grant("gl:course/ws26/teams", "DEVELOPER")];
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

const GRANTS: Record<Tool, (world: World, person: WorldPerson) => Grant[]> = {
	GITHUB: gitHubGrants,
	GITLAB: gitLabGrants,
	SLACK: slackGrants,
	OUTLINE: outlineGrants,
	// Figma does not say who is in a team or a project.
	FIGMA: () => [],
};

/** The places of one account: only places that the reader may open and that show their people, each once. */
function placesOf(world: World, person: WorldPerson, tool: Tool): PersonPlace[] {
	const open = new Set(
		world.places.filter((place) => place.readable && showsPeople(place)).map((place) => place.id),
	);
	const found = new Map<string, PersonPlace>();
	for (const { spreads, ...direct } of GRANTS[tool](world, person)) {
		if (open.has(direct.placeKey)) {
			found.set(direct.placeKey, direct);
		}
		const below =
			spreads === true
				? [...placeIdsUnder(world, direct.placeKey)].filter((id) => id !== direct.placeKey)
				: [];
		for (const placeKey of below.filter((id) => open.has(id) && !found.has(id))) {
			found.set(placeKey, {
				placeKey,
				role: direct.role,
				origin: "INHERITED",
				grantedBy: direct.placeKey,
			});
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
	// One repository was read with a gap.
	const gap = place.id === "gh:b/harbor-plugins";
	return {
		key: place.id,
		kind: kindCode(place),
		parentKey: place.parentId,
		connections: [reference.origin],
		membersVisible: showsPeople(place),
		tool: place.tool,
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
export function selectPeople(world: World): {
	places: WorkPlace[];
	tools: WorkspaceTool[];
	people: Person[];
} {
	const people = world.people.map((person) => {
		const accounts = TOOLS.filter((tool) => person.handles[tool] !== undefined).map((tool) => ({
			key: `${tool}:${person.handles[tool] ?? ""}`,
			automated: person.kind !== "PERSON",
			places: placesOf(world, person, tool),
			reference: personReference(person, tool),
		}));
		return {
			key: `p${person.id}`,
			name: person.name ?? accounts[0]?.reference.title ?? accounts[0]?.reference.nativeLabel ?? "",
			avatarUrl: accounts[0]?.reference.avatarUrl,
			accounts,
			member: memberOf(person, accounts),
		};
	});
	const visiblePlaces = world.places
		.map((place) => workPlace(world, place))
		.filter((place) => place !== undefined);
	return {
		places: visiblePlaces,
		tools: PLACE_TOOLS.map((tool) => ({
			...tool,
			connected: visiblePlaces.some((place) => place.tool === tool.key),
			workKinds: [],
		})),
		people,
	};
}
