import { linkOptions } from "@tanstack/react-router";

import { detailSearch, detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { listLevel } from "@/integrations/levels/level-kinds";
import type { PageView } from "@/lib/commands/navigation-entry";

import type { WorkGroup, WorkSearch } from "./activity/activity-search";
import { filterText, parseWorkQuery, type WorkQuery } from "./work-address";

/**
 * The links of the Work page: the group of its table, its filters, the drawer of a query and the
 * level of a person. Every one keeps the rest of the address, so a filter or a group never closes
 * what the reader set.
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

/** The query of an address: the filters that its keys name. */
export function queryOf(search: WorkSearch): WorkQuery {
	return parseWorkQuery(search);
}

/** The filters that a number or a group sets in the address of the page. `undefined` removes one. */
export type WorkFilterPatch = Pick<
	WorkQuery,
	"connection" | "type" | "status" | "place" | "person"
>;

/**
 * The link of a number or a group: the same page with the filters of `patch` set. Only the
 * workspace's view narrows to a person, so your own view never takes one.
 */
export function filterLink(workspaceSlug: string, search: WorkSearch, patch: WorkFilterPatch) {
	const next = { ...search, ...patch };
	return linkOptions({
		to: "/w/$workspaceSlug/work",
		params: { workspaceSlug },
		search: { ...next, person: next.view === "workspace" ? next.person : undefined },
	});
}

/** The link of "Show all" in the group of one type: the table lists that type alone. */
export function typeLink(workspaceSlug: string, search: WorkSearch, type: string) {
	return filterLink(workspaceSlug, search, { type: [type] });
}

/**
 * The link to the drawer that lists the work of a query, over what is open. The id of the drawer
 * is the text of the query, so a number and "Show in table" name the same work.
 */
export function listDrawerLink(workspaceSlug: string, search: WorkSearch, query: WorkQuery) {
	return linkOptions({
		to: "/w/$workspaceSlug/work",
		params: { workspaceSlug },
		search: {
			...search,
			detail: [...(search.detail ?? []), detailStackKey(listLevel(filterText(query)))],
		},
	});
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
