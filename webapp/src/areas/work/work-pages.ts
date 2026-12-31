import { linkOptions } from "@tanstack/react-router";

import type { WorkFilter } from "@/integrations/define-integration";
import { byProvider } from "@/integrations/registry";

import type { WorkGroup, WorkSearch } from "./activity/activity-search";
import { NO_OUTLINE_FILTER } from "./outline/outline-filter";
import { NO_SLACK_FILTER } from "./slack/slack-filter";
import { parseWorkQuery, toolKey, type WorkQuery } from "./work-address";

/** What the controls of the Work page change in its address. The rest of the address stays. */

type GroupFilters = Pick<WorkSearch, "tool" | "type" | "status" | "role" | WorkFilter>;

const NO_TOOL_FILTER = {
	repository: undefined,
	project: undefined,
} satisfies Record<WorkFilter, undefined>;

/** The filters of the one tool that an address names. Several or every tool have none in common. */
export function toolFilters({ tool = [] }: Pick<WorkSearch, "tool">): readonly WorkFilter[] {
	const [one, ...more] = tool;
	const adapter =
		one === undefined || more.length > 0 ? undefined : byProvider.get(one.toUpperCase());
	return adapter?.workFilters ?? [];
}

/** Whether an address shows only a part of the work of its tool, such as one repository. */
export function narrowsTool(search: Pick<WorkSearch, "tool" | WorkFilter>) {
	return toolFilters(search).some((filter) => search[filter] !== undefined);
}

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
	return status === undefined && role === undefined && !narrowsTool(search)
		? ["week", "type", "status"]
		: ["type", "status"];
}

/** The group of an address: the one it names when its filters offer that group, else their first. */
export function groupOf(search: GroupFilters & Pick<WorkSearch, "by">): WorkGroup {
	const offered = groupsOf(search);
	return search.by !== undefined && offered.includes(search.by) ? search.by : offered[0];
}

/**
 * The query of an address: the filters that its keys name. The reader's own view is about nobody
 * else, a role is always that of a person, and only one tool has the filters of its nouns.
 */
export function queryOf(search: WorkSearch): WorkQuery {
	const own = search.view !== "workspace";
	return parseWorkQuery({
		...search,
		...NO_TOOL_FILTER,
		...Object.fromEntries(toolFilters(search).map((filter) => [filter, search[filter]])),
		person: own ? undefined : search.person,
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
		...NO_TOOL_FILTER,
		...NO_SLACK_FILTER,
		tool: tool === undefined ? undefined : [tool],
		type: kept ? type : undefined,
		status: kept ? status : undefined,
		role: kept ? role : undefined,
		place: undefined,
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
