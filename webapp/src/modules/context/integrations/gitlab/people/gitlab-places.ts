import {
	structureKey,
	type MembershipAnswer,
	type MembershipFact,
	type StructurePart,
} from "@/domain/people/structure";

export interface GitLabStructure {
	groups: readonly {
		id: string;
		name: string;
		parentGroupId?: string;
		url?: string;
		avatarUrl?: string;
		server?: string;
		membersVisible: boolean;
		hidden?: boolean;
	}[];
	projects: readonly { id: string; name: string; groupId?: string; url?: string }[];
}

export const groupKey = (id: string) => structureKey("gitlab", "group", id);

export function groupPlaces(list: GitLabStructure["groups"]): StructurePart {
	return {
		structures: list.map(
			({ id, name, parentGroupId, url, avatarUrl, server, membersVisible, hidden }) => ({
				key: groupKey(id),
				kind: parentGroupId === undefined ? "GROUP" : "SUBGROUP",
				name,
				url,
				server,
				avatarUrl,
				parent: parentGroupId === undefined ? undefined : groupKey(parentGroupId),
				membersVisible,
				hidden,
			}),
		),
	};
}

/** A project is in the group that holds it directly. */
export function projectWork(list: GitLabStructure["projects"]): StructurePart {
	return {
		work: list.map(({ id, name, url, groupId }) => ({
			key: structureKey("gitlab", "project", id),
			name,
			url,
			in: groupId === undefined ? [] : [groupKey(groupId)],
		})),
	};
}

/** GitLab's own lists: groups, their subgroups, and the projects directly in each. */
export function gitlabParts(lists: GitLabStructure): StructurePart[] {
	return [groupPlaces(lists.groups), projectWork(lists.projects)];
}

export interface GitLabMemberships {
	personKey: string;
	accountKey: string;
	groups: readonly ({ id: string; fromGroupId?: string } & MembershipAnswer)[];
}

/** GitLab says which group gives an inherited or invited membership. */
export function gitlabMemberships(entries: readonly GitLabMemberships[]): MembershipFact[] {
	return entries.flatMap(({ personKey, accountKey, groups }) =>
		groups.map(({ id, role, origin, fromGroupId, expiresAt }) => ({
			person: personKey,
			account: accountKey,
			in: groupKey(id),
			roleName: role?.name,
			origin,
			from: fromGroupId === undefined ? undefined : groupKey(fromGroupId),
			expiresAt,
		})),
	);
}
