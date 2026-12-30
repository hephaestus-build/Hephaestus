import { TEAM_PROJECTS } from "./world-text";
import { need, type Tool, type WorldPlace } from "./world-types";

interface PlaceSeed {
	key: string;
	tool: Tool;
	kind: string;
	noun: readonly [string, string];
	parent?: string;
	name: string;
	description?: string;
	isPrivate?: boolean;
	isArchived?: boolean;
	/** The reader may not open it. */
	closed?: boolean;
	weight?: number;
	/** Also part of the small world. */
	small?: boolean;
}

const ORGANIZATION = ["organization", "organizations"] as const;
const REPOSITORY = ["repository", "repositories"] as const;
const TEAM = ["team", "teams"] as const;
const GROUP = ["group", "groups"] as const;
const SUBGROUP = ["subgroup", "subgroups"] as const;
const PROJECT = ["project", "projects"] as const;
const CHANNEL = ["channel", "channels"] as const;
const COLLECTION = ["collection", "collections"] as const;

const repository = (
	parent: string,
	name: string,
	weight: number,
	rest: Partial<PlaceSeed> = {},
): PlaceSeed => ({
	key: `${parent}/${name}`,
	tool: "GITHUB",
	kind: "scm.repository",
	noun: REPOSITORY,
	parent,
	name,
	weight,
	...rest,
});
const team = (
	parent: string,
	key: string,
	name: string,
	rest: Partial<PlaceSeed> = {},
): PlaceSeed => ({
	key,
	tool: "GITHUB",
	kind: "scm.team",
	noun: TEAM,
	parent,
	name,
	...rest,
});
const channel = (name: string, weight: number, rest: Partial<PlaceSeed> = {}): PlaceSeed => ({
	key: `sl:${name}`,
	tool: "SLACK",
	kind: "chat.channel",
	noun: CHANNEL,
	parent: "sl:ws",
	name,
	weight,
	...rest,
});
const collection = (
	key: string,
	name: string,
	weight: number,
	rest: Partial<PlaceSeed> = {},
): PlaceSeed => ({
	key,
	tool: "OUTLINE",
	kind: "docs.collection",
	noun: COLLECTION,
	name,
	weight,
	...rest,
});
const subgroup = (parent: string, name: string, rest: Partial<PlaceSeed> = {}): PlaceSeed => ({
	key: `${parent}/${name}`,
	tool: "GITLAB",
	kind: "scm.group",
	noun: SUBGROUP,
	parent,
	name,
	...rest,
});
const project = (
	parent: string,
	name: string,
	weight: number,
	rest: Partial<PlaceSeed> = {},
): PlaceSeed => ({
	key: `${parent}/${name}`,
	tool: "GITLAB",
	kind: "scm.repository",
	noun: PROJECT,
	parent,
	name,
	weight,
	...rest,
});

// Two repositories get most of the work, three get almost none, one is archived, one is closed to
// the reader. Real workspaces are this uneven.
const PLACES: readonly PlaceSeed[] = [
	{
		key: "gh:a",
		tool: "GITHUB",
		kind: "scm.organization",
		noun: ORGANIZATION,
		name: "tidewater-project",
		description: "Open tools for tide gauges and coastal sensors",
		small: true,
	},
	repository("gh:a", "tidewater", 40, {
		description: "Collect, check and publish readings from tide gauges and coastal sensors.",
		small: true,
	}),
	repository("gh:a", "tidewater-ui", 18, {
		description: "The web interface: stations, maps, alerts.",
		small: true,
	}),
	repository("gh:a", "tidewater-docs", 7, {
		description:
			"User and operator documentation, in six languages. Translations come in through the translation sync. Do not edit the generated files by hand.",
		small: true,
	}),
	repository("gh:a", "tidewater-cli", 6, { description: "`tw`, the command line client." }),
	repository("gh:a", "gauge-sdk-python", 5, {
		description: "Python SDK for gauge firmware and importers.",
	}),
	repository("gh:a", "gauge-sdk-typescript", 4, { description: "TypeScript SDK." }),
	repository("gh:a", "helm-charts", 3, { description: "Charts for Kubernetes." }),
	repository("gh:a", "tidewater-rfcs", 1.5, { description: "Proposals for larger changes." }),
	repository("gh:a", ".github", 0.3),
	{
		key: "gh:b",
		tool: "GITHUB",
		kind: "scm.organization",
		noun: ORGANIZATION,
		name: "tidewater-labs",
		description: "Plugins and experiments around Tidewater",
	},
	repository("gh:b", "harbor-plugins", 5, {
		description: "Community plugins for harbor authorities.",
	}),
	repository("gh:b", "tide-predict-experiments", 1),
	repository("gh:b", "legacy-importer", 0, {
		description: "The importer of version 1. Archived.",
		isArchived: true,
	}),
	repository("gh:b", "sensor-firmware-bridge-for-low-power-coastal-stations", 0.6),
	repository("gh:b", "security-advisories", 1.2, { isPrivate: true, closed: true }),
	team("gh:a", "gh:a@maintainers", "maintainers", {
		description: "Merge rights on every repository",
		small: true,
	}),
	team("gh:a", "gh:a@ingest", "ingest", { small: true }),
	team("gh:a", "gh:a@ui", "ui"),
	team("gh:a@ui", "gh:a@ui/a11y", "ui-accessibility-and-internationalization"),
	team("gh:a", "gh:a@docs", "docs"),
	team("gh:a", "gh:a@sdk", "sdk"),
	team("gh:a@sdk", "gh:a@sdk/python", "sdk-python"),
	team("gh:a@sdk", "gh:a@sdk/typescript", "sdk-typescript"),
	team("gh:a", "gh:a@release-managers", "release-managers"),
	team("gh:a", "gh:a@triage", "triage", { description: "Nobody yet" }),
	team("gh:a", "gh:a@contributors", "contributors"),
	team("gh:b", "gh:b@plugin-authors", "plugin-authors"),
	team("gh:b", "gh:b@labs-admins", "labs-admins", { isPrivate: true, closed: true }),
	{
		key: "gl:course",
		tool: "GITLAB",
		kind: "scm.group",
		noun: GROUP,
		name: "tidewater-course",
		description: "Software engineering course with the Tidewater project",
		small: true,
	},
	subgroup("gl:course", "ws26", { description: "Winter term", small: true }),
	subgroup("gl:course/ws26", "teams", { small: true }),
	subgroup("gl:course/ws26", "templates"),
	project("gl:course/ws26/templates", "project-template", 0.4, {
		description: "Start of every team project.",
	}),
	subgroup("gl:course", "staff", { isPrivate: true, closed: true }),
	project("gl:course/staff", "exam-material", 0.5, { isPrivate: true, closed: true }),
	{
		key: "sl:ws",
		tool: "SLACK",
		kind: "chat.workspace",
		noun: ["workspace", "workspaces"],
		name: "Tidewater Community",
		small: true,
	},
	channel("general", 4, { small: true }),
	channel("dev-core", 8, { description: "Ingest, scheduler, API", small: true }),
	channel("dev-ui", 5),
	channel("help", 6, { description: "Questions about running Tidewater", small: true }),
	channel("releases", 1.5),
	channel("incidents", 0.3),
	channel("course-ws26", 5),
	channel("random", 2),
	channel("ci-alerts", 6, { description: "Posted by the build" }),
	channel("maintainers", 2, { isPrivate: true, closed: true }),
	collection("ol:engineering", "Engineering", 3, { small: true }),
	collection("ol:engineering/architecture", "Architecture", 2, { parent: "ol:engineering" }),
	collection("ol:engineering/runbooks", "Runbooks", 1.5, { parent: "ol:engineering" }),
	collection("ol:engineering/runbooks/postmortems", "Postmortems", 0.4, {
		parent: "ol:engineering/runbooks",
	}),
	collection("ol:releases", "Releases", 1.5),
	collection("ol:onboarding", "Onboarding", 1),
	collection("ol:course", "Course WS26", 2),
	collection("ol:course/handbooks", "Team handbooks", 2, { parent: "ol:course" }),
	collection("ol:maintainers", "Maintainers", 1, { isPrivate: true, closed: true }),
	{
		key: "fg:team",
		tool: "FIGMA",
		kind: "design.team",
		noun: TEAM,
		name: "Tidewater Design",
		small: true,
	},
	{
		key: "fg:product",
		tool: "FIGMA",
		kind: "design.project",
		noun: PROJECT,
		parent: "fg:team",
		name: "Product",
		weight: 3,
		small: true,
	},
	{
		key: "fg:course",
		tool: "FIGMA",
		kind: "design.project",
		noun: PROJECT,
		parent: "fg:team",
		name: "Course WS26",
		weight: 2,
	},
];

export const TEAMS_GROUP = "gl:course/ws26/teams";

function pathOf(definition: PlaceSeed, parent: WorldPlace | undefined): string {
	if (parent === undefined || parent.kind === "chat.workspace") {
		return definition.name;
	}
	if (definition.kind === "scm.team") {
		return `${parent.path.split("/")[0] ?? parent.path}/${definition.name}`;
	}
	return `${parent.path}${definition.tool === "OUTLINE" ? " / " : "/"}${definition.name}`;
}

function toPlace(definition: PlaceSeed, parent: WorldPlace | undefined): WorldPlace {
	return {
		id: definition.key,
		tool: definition.tool,
		kind: definition.kind,
		noun: { one: definition.noun[0], many: definition.noun[1] },
		parentId: definition.parent,
		name: definition.name,
		path: pathOf(definition, parent),
		description: definition.description,
		isPrivate: definition.isPrivate === true,
		isArchived: definition.isArchived === true,
		readable: definition.closed !== true,
		weight: definition.weight ?? 0,
		memberIds: [],
		repositoryIds: [],
	};
}

/** Two teams fell behind; the others differ a little. */
function teamWeight(index: number): number {
	if (index === 4) {
		return 0.2;
	}
	return index === 9 ? 0.5 : 1 + (index % 4) * 0.3;
}

function teamProjects(count: number): PlaceSeed[] {
	return TEAM_PROJECTS.slice(0, count).map((name, index) =>
		project(TEAMS_GROUP, `team-${String(index + 1).padStart(2, "0")}-${name}`, teamWeight(index), {
			description: index % 3 === 0 ? undefined : "Team project of the course",
			isPrivate: true,
			small: true,
		}),
	);
}

export interface WorldPlaces {
	places: WorldPlace[];
	byId: Map<string, WorldPlace>;
	teamPlaceIds: string[];
}

export function buildPlaces(small: boolean): WorldPlaces {
	const places: WorldPlace[] = [];
	const byId = new Map<string, WorldPlace>();
	const definitions = [...PLACES, ...teamProjects(small ? 2 : TEAM_PROJECTS.length)];
	for (const definition of definitions) {
		if (small && definition.small !== true) {
			continue;
		}
		const place = toPlace(
			definition,
			definition.parent === undefined
				? undefined
				: need(byId.get(definition.parent), `place ${definition.parent}`),
		);
		places.push(place);
		byId.set(place.id, place);
	}
	return {
		places,
		byId,
		teamPlaceIds: places.filter((place) => place.parentId === TEAMS_GROUP).map((place) => place.id),
	};
}
