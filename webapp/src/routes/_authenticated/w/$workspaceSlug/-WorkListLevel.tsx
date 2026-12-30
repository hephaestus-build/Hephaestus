import { getRouteApi, Link } from "@tanstack/react-router";

import type { ActivityPeriod } from "@/areas/work/activity/activity-period";
import { useWorkList } from "@/areas/work/hooks/use-work-list";
import { filtersOf, narrow, type WorkQuery } from "@/areas/work/work-address";
import { filterLink } from "@/areas/work/work-pages";
import { typeOfKey } from "@/areas/work/work-types";
import { WorkList } from "@/areas/work/WorkList";
import { WorkIcon } from "@/components/icons/concept-icons";
import { DrawerBody } from "@/components/ui/drawer";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { itemLevel, type WorkLevel } from "@/integrations/levels/level-kinds";
import { LevelActions } from "@/integrations/levels/LevelActions";
import { ListLevelHeader } from "@/integrations/levels/ListLevelHeader";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import type { WorkLevelAt } from "@/integrations/levels/WorkLevelStack";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

const NO_SITES = { activitySources: [], workSources: [] };

/** The query of a list level in words: the types it names, as their tools call them. */
export function listTitle(id: string) {
	const types = (filtersOf(id).type ?? []).flatMap((key) => typeOfKey(key)?.label ?? []);
	return types.length > 0 ? types.join(", ") : "Work";
}

/**
 * The list of the open levels: the query that its level names, and the read of that query. A
 * stack holds one list. Over a person it holds that person's work only.
 */
export function useListLevel(
	workspaceSlug: string,
	stack: readonly WorkLevel[],
	period: ActivityPeriod,
) {
	const view = Route.useSearch({ select: (search) => search.view }) ?? "yours";
	const { grants } = Route.useRouteContext();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const index = stack.findIndex(({ kind }) => kind === "list");
	const level = stack[index];
	const under = stack[index - 1];
	const query = narrow(
		filtersOf(level?.id ?? ""),
		under?.kind === "person" ? { person: [under.id] } : {},
	);
	const list = useWorkList({
		workspaceSlug,
		view,
		query,
		period,
		workspace: workspace ?? NO_SITES,
		grants,
		enabled: level !== undefined && workspace !== undefined,
	});
	return { query, list, loading: workspace === undefined };
}

export type ListLevelRead = ReturnType<typeof useListLevel>;

/** The work that the rows of the list open, in the order of the rows. */
export function listItemIds({ list }: ListLevelRead) {
	return list?.state.status === "ready"
		? list.state.page.content.flatMap(({ id }) => (id === "" ? [] : [id]))
		: [];
}

function tableFilters({ connection, type, status, place, person }: WorkQuery) {
	return { connection, type, status, place, person };
}

/**
 * The work behind a number, a lane, a bar or a mark of a chart: its query in words, a link that
 * sets the query as the filter of the page, and its rows. Where the read cannot answer the query,
 * the level shows no rows: a wider list would show work that the query leaves out.
 */
export function WorkListLevel({
	workspaceSlug,
	id,
	at,
	read: { query, list, loading },
}: {
	workspaceSlug: string;
	/** The text of the query, as the address writes it. */
	id: string;
	at: WorkLevelAt;
	read: ListLevelRead;
}) {
	const search = Route.useSearch();
	return (
		<>
			<ListLevelHeader
				nested={at.nested}
				path={at.path}
				mark={WorkIcon}
				title={listTitle(id)}
				loading={loading}
				actions={
					<LevelActions
						work={
							<Link
								{...filterLink(
									workspaceSlug,
									{ ...search, detail: undefined, at: undefined },
									tableFilters(query),
								)}
							/>
						}
					/>
				}
			/>
			<DrawerBody>
				{list !== undefined && (
					<WorkList {...list} itemLink={(itemId) => <WorkLevelLink level={itemLevel(itemId)} />} />
				)}
			</DrawerBody>
		</>
	);
}
