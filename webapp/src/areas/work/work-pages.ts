import { linkOptions } from "@tanstack/react-router";

import type { ProviderOrigin } from "@/api/types.gen";

import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import type { PageView } from "@/lib/commands/navigation-entry";

import type { WorkGroup, WorkSearch } from "./activity/activity-search";
import { parseWorkQuery, toolKey, type WorkQuery } from "./work-address";

/**
 * The links of the Work page: the group of its table, its filters and the level of a person.
 * Every one keeps the rest of the address, so a filter or a group never closes what the reader
 * set.
 */

/** The groups that a view offers, the first as its own. Your own work has one person. */
export function groupsOf(view: PageView): readonly [WorkGroup, ...WorkGroup[]] {
	return view === "yours" ? ["type", "place"] : ["person", "type", "place"];
}

/** The group of an address: the one it names when its view offers that group, else the view's first. */
export function groupOf({ view = "yours", by }: Pick<WorkSearch, "view" | "by">): WorkGroup {
	const offered = groupsOf(view);
	return by !== undefined && offered.includes(by) ? by : offered[0];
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
		},
	});
}

/** The link of "Show all" in the group of one type: the table lists that type alone. */
export function typeLink(workspaceSlug: string, search: WorkSearch, type: string) {
	return filterLink(workspaceSlug, search, { type: [type] });
}

/** The link of a group in "Group by". The view's own group leaves the address. */
export function groupLink(workspaceSlug: string, search: WorkSearch, by: WorkGroup) {
	return linkOptions({
		to: "/w/$workspaceSlug/work",
		params: { workspaceSlug },
		search: { ...search, by: by === groupsOf(search.view ?? "yours")[0] ? undefined : by },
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
