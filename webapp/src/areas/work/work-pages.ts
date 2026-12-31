import { linkOptions } from "@tanstack/react-router";

import type { ProviderOrigin } from "@/api/types.gen";

import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";

import type { WorkGroup, WorkSearch } from "./activity/activity-search";
import { NO_OUTLINE_FILTER } from "./outline/outline-filter";
import { parseWorkQuery, toolKey, type WorkQuery } from "./work-address";

/**
 * The links of the Work page: the group of its table, its filters and the level of a person.
 * Every one keeps the rest of the address, so a filter or a group never closes what the reader
 * set.
 */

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

/**
 * The query of an address: the filters that its keys name. The page still names one connection
 * as `source`. An address without `tool` then asks for the tool of that connection, which the
 * connections that the reader sees name.
 */
export function queryOf(
	search: WorkSearch,
	connections: readonly ProviderOrigin[] = [],
): WorkQuery {
	const ofSource = connections.find((origin) => origin.sourceKey === search.source);
	return parseWorkQuery({
		...search,
		tool: search.tool ?? (ofSource && [toolKey(ofSource.provider)]),
	});
}

/** The filters that a number or a group sets in the address of the page. `undefined` removes one. */
export type WorkFilterPatch = Pick<
	WorkQuery,
	"tool" | "type" | "status" | "place" | "person" | "team"
>;

/**
 * The link of a number or a group: the same page with the filters of `patch` set. Only the
 * workspace's view narrows to a person, so your own view never takes one.
 */
export function filterLink(workspaceSlug: string, search: WorkSearch, patch: WorkFilterPatch) {
	const { team, ...filters } = patch;
	const next = { ...search, ...filters };
	return linkOptions({
		to: "/w/$workspaceSlug/work",
		params: { workspaceSlug },
		search: {
			...next,
			person: next.view === "workspace" ? next.person : undefined,
			// The page has one team.
			team: "team" in patch ? team?.[0] : search.team,
			// A tool replaces the page's own key of a connection, with its repositories. A link
			// that names no tool leaves the connection of the page.
			...(patch.tool !== undefined && { source: undefined, repo: undefined }),
			// The filters of one tool mean nothing under another.
			...("tool" in patch && NO_OUTLINE_FILTER),
		},
	});
}

/** The link of "Show all" in the group of one type: the table lists that type alone. */
export function typeLink(workspaceSlug: string, search: WorkSearch, type: string) {
	return filterLink(workspaceSlug, search, { type: [type] });
}

/** The link of a group in "Group by". The first group of the filters leaves the address. */
export function groupLink(workspaceSlug: string, search: WorkSearch, by: WorkGroup) {
	return linkOptions({
		to: "/w/$workspaceSlug/work",
		params: { workspaceSlug },
		search: { ...search, by: by === groupsOf(search)[0] ? undefined : by },
	});
}

/** The link to the work of a person by their key in People: their level over the workspace's view. */
export function personWorkLink(workspaceSlug: string, key: string) {
	return linkOptions({
		to: "/w/$workspaceSlug/work",
		params: { workspaceSlug },
		search: { view: "workspace", ...detailSearch({ kind: "person", id: key }) },
	});
}
