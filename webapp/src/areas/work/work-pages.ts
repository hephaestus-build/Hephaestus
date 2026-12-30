import { linkOptions } from "@tanstack/react-router";

import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import type { PageView } from "@/lib/commands/navigation-entry";

import { type WorkGroup, type WorkSearch, workSearchSchema } from "./activity/activity-search";

/**
 * The links of the Work page: the group of its table, its filters and the level of a person. Every
 * one keeps the rest of the address, so a filter or a group never closes what the reader set.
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

/** The filters of the table, in the order that their text names them. */
const FILTER_KEYS = ["connection", "type", "status", "place", "person"] as const;

const filterSchema = workSearchSchema.pick({
	connection: true,
	type: true,
	status: true,
	place: true,
	person: true,
});

/** The filters of the Work page that a number or a group can set. */
export type WorkPageFilters = Pick<WorkSearch, (typeof FILTER_KEYS)[number]>;

/** What a link changes: the filters it names. `undefined` removes one. */
export type WorkFilterPatch = Partial<WorkPageFilters>;

/**
 * The one text of a filter: its keys as an address writes them, in one order,
 * `type=gitlab.merge_request&status=open`. It is the id of the drawer that lists the work behind
 * a number, so the same filters always open the same drawer.
 */
export function filterText(filters: WorkFilterPatch): string {
	const text = new URLSearchParams();
	for (const key of FILTER_KEYS) {
		for (const value of filters[key] ?? []) {
			text.append(key, value);
		}
	}
	return text.toString();
}

/** The filters that a text names. A key that is no filter is left out, and text without one gives none. */
export function filtersOf(text: string): WorkPageFilters {
	const keys = new URLSearchParams(text);
	return filterSchema.parse(Object.fromEntries(FILTER_KEYS.map((key) => [key, keys.getAll(key)])));
}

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
