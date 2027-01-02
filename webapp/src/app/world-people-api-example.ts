import type { AccountRef, Person, PersonAccount, Tool as WorkspaceTool } from "@/api/types.gen";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import type {
	GitHubMemberships,
	GitHubStructure,
} from "@/modules/context/integrations/github/people/github-places";
import type {
	GitLabMemberships,
	GitLabStructure,
} from "@/modules/context/integrations/gitlab/people/gitlab-places";

import { personReference, placeReference } from "@/stories/world/world-api";
import {
	DAY,
	TOOLS,
	type Tool,
	type World,
	type WorldPerson,
	type WorldPlace,
} from "@/stories/world/world-types";

const role = (code: string, name: string) => ({ code, name });
const GITHUB_ROLES = {
	ADMIN: role("ADMIN", "Owner"),
	MAINTAINER: role("MAINTAINER", "Maintainer"),
	MEMBER: role("MEMBER", "Member"),
};
const GITLAB_ROLES = {
	OWNER: role("OWNER", "Owner"),
	DEVELOPER: role("DEVELOPER", "Developer"),
	REPORTER: role("REPORTER", "Reporter"),
};
const TOOL_NAMES: Pick<WorkspaceTool, "key" | "name">[] = [
	{
		key: "GITHUB",
		name: "GitHub",
	},
	{
		key: "GITLAB",
		name: "GitLab",
	},
	{
		key: "SLACK",
		name: "Slack",
	},
	{
		key: "OUTLINE",
		name: "Outline",
	},
	{
		key: "FIGMA",
		name: "Figma",
	},
];

const leads = (person: WorldPerson) => person.role === "maintainer";
const open = (world: World, tool: string, kind: string) =>
	world.places.flatMap((place) => {
		const reference = placeReference(place);
		return place.tool === tool &&
			place.kind === kind &&
			place.readable &&
			isVisibleReference(reference)
			? [
					{
						place,
						listed: {
							id: place.id,
							name: place.name,
							url: reference.url,
							server: reference.origin.host,
						},
						avatarUrl: reference.avatarUrl,
					},
				]
			: [];
	});
const organizationOf = (team: WorldPlace) => team.id.split("@")[0] ?? team.id;

/** One repository was read with a gap. */
const READ_WITH_GAP = "gh:b/harbor-plugins";

/** GitHub's own lists: organizations, teams with their parent team, and repositories with their teams. */
function gitHubStructure(world: World): Omit<GitHubStructure, "repositories"> & {
	repositories: (GitHubStructure["repositories"][number] & { complete: boolean })[];
} {
	const teams = open(world, "GITHUB", "scm.team");
	return {
		organizations: open(world, "GITHUB", "scm.organization").map(
			({ place, listed, avatarUrl }) => ({
				...listed,
				login: place.path,
				avatarUrl,
				membersVisible: true,
			}),
		),
		teams: teams.map(({ place, listed }) => ({
			...listed,
			organizationId: organizationOf(place),
			parentTeamId: place.parentId?.includes("@") === true ? place.parentId : undefined,
			membersVisible: true,
		})),
		repositories: open(world, "GITHUB", "github.repository").map(({ place, listed }) => ({
			...listed,
			organizationId: place.parentId,
			teamIds: teams
				.filter((team) => team.place.repositoryIds.includes(place.id))
				.map((team) => team.place.id),
			complete: place.id !== READ_WITH_GAP,
		})),
	};
}

/** GitLab's own lists: groups with their parent group, and projects with their group. */
function gitLabStructure(world: World): GitLabStructure {
	return {
		groups: open(world, "GITLAB", "scm.group").map(({ place, listed, avatarUrl }) => ({
			...listed,
			path: place.path,
			parentGroupId: place.parentId,
			avatarUrl,
			membersVisible: true,
		})),
		projects: open(world, "GITLAB", "gitlab.project").map(({ place, listed }) => ({
			...listed,
			path: place.path,
			groupId: place.parentId,
		})),
	};
}

const accountKey = (person: WorldPerson, tool: Tool) => `${tool}:${person.handles[tool] ?? ""}`;

/** Organizations and teams of each person with a GitHub account, as far as the reader sees them. */
function gitHubMemberships(world: World, structure: GitHubStructure): GitHubMemberships[] {
	const seen = new Set(structure.organizations.map((organization) => organization.id));
	return world.people
		.filter((person) => person.handles.GITHUB !== undefined && person.kind === "PERSON")
		.map((person) => {
			const teams = person.outside
				? []
				: structure.teams.filter((team) =>
						world.places.some(
							(place) => place.id === team.id && place.memberIds.includes(person.id),
						),
					);
			const organizations = new Set(
				person.outside ? [] : ["gh:a", ...teams.flatMap((team) => team.organizationId ?? [])],
			);
			return {
				personKey: `p${person.id}`,
				accountKey: accountKey(person, "GITHUB"),
				organizations: [...organizations]
					.filter((id) => seen.has(id))
					.map((id) => ({ id, role: leads(person) ? GITHUB_ROLES.ADMIN : GITHUB_ROLES.MEMBER })),
				teams: teams.map(({ id }) => ({
					id,
					role: leads(person) ? GITHUB_ROLES.MAINTAINER : GITHUB_ROLES.MEMBER,
				})),
			};
		});
}

/**
 * Tutors own the course group. Students develop in the group of the teams, one of them is still
 * invited. A membership that a parent group gives is not in this answer: the members of a group have it.
 */
function gitLabMemberships(world: World, structure: GitLabStructure): GitLabMemberships[] {
	const seen = new Set(structure.groups.map((group) => group.id));
	const groupsOf = (person: WorldPerson): GitLabMemberships["groups"] => {
		if (person.role === "tutor") {
			return [{ id: "gl:course", role: GITLAB_ROLES.OWNER, origin: "DIRECT" }];
		}
		if (person.teamPlaceId === undefined) {
			return leads(person)
				? [{ id: "gl:course", role: GITLAB_ROLES.REPORTER, origin: "DIRECT" }]
				: [];
		}
		const invited = person.id === world.cast.student;
		return [
			{
				id: "gl:course/ws26/teams",
				role: GITLAB_ROLES.DEVELOPER,
				origin: invited ? "INVITED" : "DIRECT",
				expiresAt: invited ? new Date(world.now.getTime() + 14 * DAY) : undefined,
			},
		];
	};
	return world.people
		.filter((person) => person.handles.GITLAB !== undefined)
		.map((person) => ({
			personKey: `p${person.id}`,
			accountKey: accountKey(person, "GITLAB"),
			groups: groupsOf(person).filter((group) => seen.has(group.id)),
		}));
}

const HAS_ACCOUNT = new Set(["maintainer", "core", "regular", "tutor"]);

/** The Hephaestus account of a person. Newcomers, visitors and a third of the students have none. */
function memberOf(
	person: WorldPerson,
	accounts: Pick<PersonAccount, "reference">[],
): AccountRef | undefined {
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

/**
 * The people of the workspace, and each tool's own lists with the same ids: an id in a membership
 * is the id of an organization, team or group here. Slack and Outline give accounts only.
 */
export function selectPeople(world: World) {
	const people = world.people.map((person): Person => {
		const accounts = TOOLS.filter((tool) => person.handles[tool] !== undefined).map((tool) => ({
			key: accountKey(person, tool),
			automated: person.kind !== "PERSON",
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
	const github = gitHubStructure(world);
	const gitlab = gitLabStructure(world);
	const connected = new Set<string>(
		world.places.filter((place) => place.readable).map((place) => place.tool),
	);
	return {
		structures: { github, gitlab },
		memberships: {
			github: gitHubMemberships(world, github),
			gitlab: gitLabMemberships(world, gitlab),
		},
		tools: TOOL_NAMES.map((tool) => ({
			...tool,
			connected: connected.has(tool.key),
			placeKinds: [],
			types: [],
		})),
		people,
	};
}
