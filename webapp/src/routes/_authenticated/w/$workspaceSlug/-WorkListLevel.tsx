import { getRouteApi, Link } from "@tanstack/react-router";

import { type ActivityPeriod, periodLabel } from "@/areas/work/activity/activity-period";
import { chartDays, chartLevelId, chartLevelOf } from "@/areas/work/chart-level";
import { useChartDetail } from "@/areas/work/hooks/use-chart-detail";
import { useWorkList } from "@/areas/work/hooks/use-work-list";
import type { ChartPeriod } from "@/areas/work/overview/chart-detail";
import { ChartDetail } from "@/areas/work/overview/ChartDetail";
import { chartTitle } from "@/areas/work/overview/overview-order";
import { narrow, type WorkQuery } from "@/areas/work/work-address";
import { filterLink } from "@/areas/work/work-pages";
import { typeOfKey } from "@/areas/work/work-types";
import { WorkList } from "@/areas/work/WorkList";
import { WorkIcon } from "@/components/icons/concept-icons";
import { detailStackKey, stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { DrawerBody } from "@/components/ui/drawer";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import { itemLevel, listLevel, type WorkLevel } from "@/integrations/levels/level-kinds";
import { LevelActions } from "@/integrations/levels/LevelActions";
import { LevelBlock, LevelBody } from "@/integrations/levels/LevelBody";
import { ListLevelHeader } from "@/integrations/levels/ListLevelHeader";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import type { WorkLevelAt } from "@/integrations/levels/WorkLevelStack";
import { useSearchState } from "@/lib/search-params";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

const NO_SITES = { activitySources: [], workSources: [] };

/**
 * A list level in words: the types that its query names, as their tools call them, else the
 * title of its chart.
 */
export function listTitle(id: string) {
	const { chart, query } = chartLevelOf(id);
	const types = (query.type ?? []).flatMap((key) => typeOfKey(key)?.label ?? []);
	if (types.length > 0) {
		return types.join(", ");
	}
	return (chart && chartTitle(chart)) ?? "Work";
}

/**
 * The list of the open levels: what its level names, and the reads of that. A stack holds one
 * list. Over a person it holds that person's work only. The detail of a chart counts its own
 * days, and a list of work alone counts the days of the page.
 */
export function useListLevel(
	workspaceSlug: string,
	stack: readonly WorkLevel[],
	pagePeriod: ActivityPeriod,
) {
	const search = Route.useSearch();
	const { grants } = Route.useRouteContext();
	const { workspaces } = useActiveWorkspaceSlug();
	const today = new Date(useNow());
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const index = stack.findIndex(({ kind }) => kind === "list");
	const open = stack[index];
	const under = stack[index - 1];
	const named = chartLevelOf(open?.id ?? "");
	const level = {
		...named,
		query: narrow(named.query, under?.kind === "person" ? { person: [under.id] } : {}),
	};
	const days =
		level.chart === undefined
			? { named: undefined, period: pagePeriod }
			: chartDays(level, pagePeriod, today);
	const sites = { workspace: workspace ?? NO_SITES, grants };
	const list = useWorkList({
		workspaceSlug,
		view: search.view ?? "yours",
		query: level.query,
		period: days.period,
		...sites,
		// The numbers of a chart are not all work of code. Its rows are those of a type it names.
		enabled:
			open !== undefined &&
			workspace !== undefined &&
			(level.chart === undefined || level.query.type !== undefined),
	});
	const chart = useChartDetail({ workspaceSlug, search, level, period: days.period, ...sites });
	return { level, days, list, chart, loading: workspace === undefined };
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
 * sets the query as the filter of the page, and its rows. For a chart of the overview the rows
 * stand in the detail of that chart, which has its own period. Where the read cannot answer the
 * query, the level shows no rows: a wider list would show work that the query leaves out.
 */
export function WorkListLevel({
	workspaceSlug,
	id,
	at,
	read: { level, days, list, chart, loading },
}: {
	workspaceSlug: string;
	/** The text of the level, as the address writes it. */
	id: string;
	at: WorkLevelAt;
	read: ListLevelRead;
}) {
	const search = Route.useSearch();
	const setSearch = useSearchState();
	// Links and the period write the level as its id names it, without what the level under it adds.
	const named = chartLevelOf(id);
	// The period belongs to this level. It changes the level's own id, in the same history entry.
	const changePeriod = (period: ChartPeriod) => {
		const here = detailStackKey(listLevel(id));
		const next = detailStackKey(listLevel(chartLevelId({ ...named, period })));
		void setSearch(
			(previous) => ({
				...previous,
				detail: stackInSearch(previous.detail).map((key) => (key === here ? next : key)),
			}),
			{ state: true, replace: true },
		);
	};
	const rows =
		list === undefined ? undefined : (
			<WorkList {...list} itemLink={(itemId) => <WorkLevelLink level={itemLevel(itemId)} />} />
		);
	return (
		<>
			<ListLevelHeader
				nested={at.nested}
				path={at.path}
				mark={WorkIcon}
				title={listTitle(id)}
				period={chart === undefined ? undefined : periodLabel(days.period)}
				loading={loading}
				actions={
					<LevelActions
						table={
							<Link
								{...filterLink(
									workspaceSlug,
									{ ...search, detail: undefined, at: undefined },
									tableFilters(level.query),
								)}
							/>
						}
					/>
				}
			/>
			{chart === undefined ? (
				<DrawerBody>{rows}</DrawerBody>
			) : (
				<LevelBody>
					<ChartDetail
						state={chart}
						period={days.named}
						onPeriodChange={changePeriod}
						markLink={(patch) => (
							<WorkLevelLink
								level={listLevel(chartLevelId({ ...named, query: narrow(named.query, patch) }))}
							/>
						)}
						itemLink={(itemId, arrival) => (
							<WorkLevelLink level={itemLevel(itemId)} levelSearch={{ at: arrival }} />
						)}
						items={rows === undefined ? undefined : <LevelBlock title="Work">{rows}</LevelBlock>}
					/>
				</LevelBody>
			)}
		</>
	);
}
