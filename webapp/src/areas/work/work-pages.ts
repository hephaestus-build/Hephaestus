import { linkOptions } from "@tanstack/react-router";

import type { WorkGroup, WorkSearch } from "./activity/activity-search";
import { NO_OUTLINE_FILTER } from "./outline/outline-filter";
import { parseWorkQuery, toolKey, type WorkQuery } from "./work-address";

/** What the controls of the Work page change in its address. The rest of the address stays. */

type GroupFilters = Pick<WorkSearch, "type" | "status" | "role" | "repository" | "project">;

/**
 * The groups that the filters of an address offer, the first as their own. Only the activity of one
 * type counts by week, and only stored work has a status, a role, a repository or a project. The
 * statuses of two types are not one list, so they need one type.
 */
export function groupsOf(search: GroupFilters): readonly [WorkGroup, ...WorkGroup[]] {
	const { type, status, role } = search;
	if (type?.length !== 1 || status?.length === 1) {
		return ["type"];
	}
	return status === undefined && role === undefined && !narrowsPlace(search)
		? ["week", "type", "status"]
		: ["type", "status"];
}

/** Whether an address shows the work of some repositories or projects only. */
export function narrowsPlace({ repository, project }: Pick<WorkSearch, "repository" | "project">) {
	return repository !== undefined || project !== undefined;
}

/** The one tool that an address names, `undefined` for several or every tool. */
export function onlyTool({ tool: [one, ...more] = [] }: Pick<WorkSearch, "tool">) {
	return more.length === 0 ? one : undefined;
}

/** The group of an address: the one it names when its filters offer that group, else their first. */
export function groupOf(search: GroupFilters & Pick<WorkSearch, "by">): WorkGroup {
	const offered = groupsOf(search);
	return search.by !== undefined && offered.includes(search.by) ? search.by : offered[0];
}

/**
 * The query of an address: the filters that its keys name. The reader's own view is about nobody
 * else, a role is always that of a person, and a repository or a project is one of its tool.
 */
export function queryOf(search: WorkSearch): WorkQuery {
	const own = search.view !== "workspace";
	const tool = onlyTool(search);
	return parseWorkQuery({
		...search,
		person: own ? undefined : search.person,
		repository: tool === "github" ? search.repository : undefined,
		project: tool === "gitlab" ? search.project : undefined,
		role: own || search.person !== undefined ? search.role : undefined,
	});
}

/** What the choice of a type changes in the address. The statuses and the groups are those of a type. */
export function typeSearch(type?: string): Partial<WorkSearch> {
	return { type: type === undefined ? undefined : [type], status: undefined, by: undefined };
}

/**
 * What the choice of a tool changes in the address, `undefined` for every tool. The filters of one
 * tool mean nothing under another, and a type belongs to its tool.
 */
export function toolSearch(
	{ type, status, role }: GroupFilters,
	tool?: string,
): Partial<WorkSearch> {
	const kept =
		tool === undefined || type?.every((key) => toolKey(key.split(".")[0] ?? "") === tool) === true;
	return {
		...NO_OUTLINE_FILTER,
		tool: tool === undefined ? undefined : [tool],
		type: kept ? type : undefined,
		status: kept ? status : undefined,
		role: kept ? role : undefined,
		place: undefined,
		repository: undefined,
		project: undefined,
		detail: undefined,
	};
}

/** The link of a group in "Group by". The first group of the filters leaves the address. */
export function groupLink(workspaceSlug: string, search: WorkSearch, by: WorkGroup) {
	return linkOptions({
		to: "/w/$workspaceSlug/work",
		params: { workspaceSlug },
		search: { ...search, by: by === groupsOf(search)[0] ? undefined : by },
	});
}
