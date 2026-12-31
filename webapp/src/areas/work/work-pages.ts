import { linkOptions } from "@tanstack/react-router";

import type { WorkGroup, WorkSearch } from "./activity/activity-search";
import { NO_OUTLINE_FILTER } from "./outline/outline-filter";
import { parseWorkQuery, toolKey, type WorkQuery } from "./work-address";

/** What the controls of the Work page change in its address. The rest of the address stays. */

/**
 * The groups that the filters of an address offer, the first as their own. Only the activity of one
 * type counts by week, and a status is no fact of activity.
 */
export function groupsOf({
	type,
	status,
}: Pick<WorkSearch, "type" | "status">): readonly [WorkGroup, ...WorkGroup[]] {
	return type?.length === 1 && status === undefined ? ["week", "type"] : ["type"];
}

/** The group of an address: the one it names when its filters offer that group, else their first. */
export function groupOf(search: Pick<WorkSearch, "by" | "type" | "status">): WorkGroup {
	const offered = groupsOf(search);
	return search.by !== undefined && offered.includes(search.by) ? search.by : offered[0];
}

/** The query of an address: the filters that its keys name. */
export function queryOf(search: WorkSearch): WorkQuery {
	return parseWorkQuery(search);
}

/**
 * What the choice of a tool changes in the address, `undefined` for every tool. The filters of one
 * tool mean nothing under another, and a type belongs to its tool.
 */
export function toolSearch(
	{ type, status }: Pick<WorkSearch, "type" | "status">,
	tool?: string,
): Partial<WorkSearch> {
	const kept =
		tool === undefined || type?.every((key) => toolKey(key.split(".")[0] ?? "") === tool) === true;
	return {
		...NO_OUTLINE_FILTER,
		tool: tool === undefined ? undefined : [tool],
		type: kept ? type : undefined,
		status: kept ? status : undefined,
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
