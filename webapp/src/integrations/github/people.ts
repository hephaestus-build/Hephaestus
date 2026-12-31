import { UsersRoundIcon } from "lucide-react";
import {
	structureKey,
	type MembershipAnswer,
	type MembershipFact,
	type PeopleAdapter,
	type PeopleColumn,
	type StructureView,
	type StructurePart,
} from "@/integrations/people/structure";
import { Mark } from "./components/Mark";
import { RepositoryIcon } from "./scope";
import { tool } from "./tool";

const role: PeopleColumn = {
	title: "Role",
	text: (member) => member.roleName,
};
const holds = { title: "Repositories", icon: RepositoryIcon };

export const people: PeopleAdapter = {
	provider: tool.provider,
	structures: new Map<string, StructureView>([
		[
			"ORGANIZATION",
			{ name: "Organization", icon: Mark, children: "Teams", holds, columns: [role] },
		],
		[
			"TEAM",
			{
				name: "Team",
				hides: true,
				icon: UsersRoundIcon,
				children: "Child teams",
				holds,
				columns: [role],
			},
		],
	]),
};

interface Listed {
	id: string;
	name: string;
	url?: string;
	server?: string;
}
export interface GitHubStructure {
	organizations: readonly (Listed & { avatarUrl?: string; membersVisible: boolean })[];
	teams: readonly (Listed & {
		organizationId?: string;
		parentTeamId?: string;
		membersVisible: boolean;
		hidden?: boolean;
	})[];
	repositories: readonly (Listed & { organizationId?: string; teamIds: readonly string[] })[];
}

export const organizationKey = (id: string) => structureKey("github", "organization", id);
export const teamKey = (id: string) => structureKey("github", "team", id);

export function organizationPlaces(list: GitHubStructure["organizations"]): StructurePart {
	return {
		structures: list.map(({ id, name, url, server, avatarUrl, membersVisible }) => ({
			key: organizationKey(id),
			kind: "ORGANIZATION",
			name,
			url,
			server,
			avatarUrl,
			membersVisible,
		})),
	};
}

/** A child team is under its parent team. Every other team is under its organization. */
export function teamPlaces(list: GitHubStructure["teams"]): StructurePart {
	return {
		structures: list.map(
			({ id, name, url, server, organizationId, parentTeamId, membersVisible, hidden }) => {
				const organization =
					organizationId === undefined ? undefined : organizationKey(organizationId);
				return {
					key: teamKey(id),
					kind: "TEAM",
					name,
					url,
					server,
					parent: parentTeamId === undefined ? organization : teamKey(parentTeamId),
					membersVisible,
					hidden,
				};
			},
		),
	};
}

/** A repository is in its organization and in each team that can access it. */
export function repositoryWork(list: GitHubStructure["repositories"]): StructurePart {
	return {
		work: list.map(({ id, name, url, organizationId, teamIds }) => ({
			key: structureKey("github", "repository", id),
			name,
			url,
			in: [
				...(organizationId === undefined ? [] : [organizationKey(organizationId)]),
				...teamIds.map(teamKey),
			],
		})),
	};
}

/** GitHub's own lists: organizations, their teams and child teams, and the repositories of each. */
export function githubParts(lists: GitHubStructure): StructurePart[] {
	return [
		organizationPlaces(lists.organizations),
		teamPlaces(lists.teams),
		repositoryWork(lists.repositories),
	];
}

export interface GitHubMemberships {
	personKey: string;
	accountKey: string;
	organizations: readonly ({ id: string } & MembershipAnswer)[];
	teams: readonly ({ id: string } & MembershipAnswer)[];
}

export function githubMemberships(entries: readonly GitHubMemberships[]): MembershipFact[] {
	return entries.flatMap(({ personKey, accountKey, organizations, teams }) =>
		[
			...organizations.map(({ id, role: held }) => ({ in: organizationKey(id), held })),
			...teams.map(({ id, role: held }) => ({ in: teamKey(id), held })),
		].map(({ in: key, held }) => ({
			person: personKey,
			account: accountKey,
			in: key,
			roleName: held?.name,
		})),
	);
}
