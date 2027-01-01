import { FolderIcon } from "lucide-react";
import {
	structureKey,
	type MembershipAnswer,
	type MembershipFact,
	type PeopleAdapter,
	type PeopleColumn,
	type StructureView,
	type StructurePart,
} from "@/domain/people/structure";
import { Mark } from "./components/Mark";
import { ProjectIcon } from "./declaration/scope";
import { tool } from "./tool";

const sources = new Map([
	["DIRECT", "Direct"],
	["INHERITED", "Inherited"],
	["INVITED", "Invited"],
]);
const columns: PeopleColumn[] = [
	{ title: "Role", text: (member) => member.roleName },
	{
		title: "Source",
		text: ({ origin, from }) => {
			if (from !== undefined && origin === "INHERITED") {
				return `Inherited from ${from}`;
			}
			if (from !== undefined && origin === "INVITED") {
				return `Invited from ${from}`;
			}
			return sources.get(origin ?? "");
		},
	},
	{ title: "Expires", text: (member) => member.expiresAt, detail: (value) => `Expires ${value}` },
];
const group = {
	hides: true,
	children: "Subgroups",
	holds: { title: "Projects", icon: ProjectIcon },
	columns,
};

export const people: PeopleAdapter = {
	provider: tool.provider,
	structures: new Map<string, StructureView>([
		["GROUP", { name: "Group", icon: Mark, ...group }],
		["SUBGROUP", { name: "Subgroup", icon: FolderIcon, ...group }],
	]),
};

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
