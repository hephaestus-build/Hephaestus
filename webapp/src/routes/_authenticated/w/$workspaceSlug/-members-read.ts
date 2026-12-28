import { listMembershipsOptions } from "@/api/@tanstack/react-query.gen";
import type { MemberFilter } from "@/areas/workspaces/admin/members/workspace-members";
import type { WorkspaceMembersTableView } from "@/areas/workspaces/admin/members/WorkspaceMembersTable";
import { hasText } from "@/lib/text";

// The route's loader and component share these reads, so they live outside the route file (`prefetchPageRead`).

/** The address's search, as the route validates it. */
export interface MembersSearch {
	choice?: MemberFilter;
	hidden?: boolean;
	former?: boolean;
	q?: string;
	team?: string;
	sort?: "name" | "username";
	desc?: boolean;
	page?: number;
	size?: number;
}

/** The table's view from the address: a value the address leaves out is its default. */
export function viewOf(search: MembersSearch): WorkspaceMembersTableView {
	return {
		choice: search.choice,
		q: search.q ?? "",
		team: search.team ?? "all",
		sort: search.sort ?? "name",
		desc: search.desc ?? false,
		page: search.page ?? 0,
		size: search.size ?? 10,
	};
}

/** The page's member read, shared by its loader and its component so both hit one cache entry. */
export function membersRead(
	workspaceSlug: string,
	view: WorkspaceMembersTableView,
	{ hidden, former }: MembersSearch,
	accountId?: string,
) {
	return listMembershipsOptions({
		path: { workspaceSlug },
		query: {
			accountId,
			filter: view.choice,
			hidden,
			former,
			q: hasText(view.q.trim()) ? view.q.trim() : undefined,
			team: view.team === "all" || view.team === "none" ? undefined : view.team,
			active: (view.team === "none" && former !== true && view.choice === undefined) || undefined,
			withoutTeam: view.team === "none" || undefined,
			page: view.page,
			size: view.size,
			sort: [`${view.sort},${view.desc ? "desc" : "asc"}`],
		},
	});
}
