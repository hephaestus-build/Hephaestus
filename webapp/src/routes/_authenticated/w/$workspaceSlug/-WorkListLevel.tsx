import { getRouteApi, lazyRouteComponent } from "@tanstack/react-router";
import { Suspense } from "react";

import type { ProviderReference } from "@/api/types.gen";

import { type ActivityPeriod, periodLabel } from "@/areas/work/activity/activity-period";
import { chartDays, chartLevelOf } from "@/areas/work/chart-level";
import { useWorkList } from "@/areas/work/hooks/use-work-list";
import { chartTitle } from "@/areas/work/overview/overview-order";
import { workQuestion } from "@/areas/work/work-question";
import { WorkIcon } from "@/components/icons/concept-icons";
import { DrawerBody } from "@/components/ui/drawer";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import type { WorkLevel } from "@/integrations/levels/level-kinds";
import { LevelBody } from "@/integrations/levels/LevelBody";
import { LevelLoading } from "@/integrations/levels/LevelStates";
import { ListLevelHeader } from "@/integrations/levels/ListLevelHeader";
import type { WorkLevelAt } from "@/integrations/levels/WorkLevelStack";
import { workTypeOfKey } from "@/integrations/registry";
import { isVisibleReference } from "@/lib/item-reference";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

// The charts and the table load when a list level opens, not with the page.
const WorkListBody = lazyRouteComponent(async () => import("./-WorkListBody"), "WorkListBody");

const NO_SITES = { activitySources: [], workSources: [] };

/**
 * A list level in words: the types that its query names, as their tools call them, else the
 * title of its chart.
 */
export function listTitle(id: string) {
	const { chart, query } = chartLevelOf(id);
	const types = (query.type ?? []).flatMap((key) => workTypeOfKey(key)?.label ?? []);
	if (types.length > 0) {
		return types.join(", ");
	}
	return (chart && chartTitle(chart)) ?? "Work";
}

/**
 * The list of the open levels: what its level names, and the read of its rows. A stack holds one
 * list. The detail of a chart counts its own days, and a list of work alone counts the days of its
 * query, else those of the page.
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
	const level = chartLevelOf(open?.id ?? "");
	const days =
		level.chart === undefined
			? { named: undefined, period: pagePeriod }
			: chartDays(level, pagePeriod, today);
	const sites = { workspace: workspace ?? NO_SITES, grants };
	const listed =
		open !== undefined &&
		workspace !== undefined &&
		// The numbers of a chart are not all work. Its rows are those of a type it names.
		(level.chart === undefined || level.query.type !== undefined) &&
		// A person's level has their login, and the list takes the key of a person. Asked for a
		// login it answers that there is no work.
		stack[index - 1]?.kind !== "person";
	const question = listed
		? workQuestion(level.query, {
				own: (search.view ?? "yours") === "yours",
				period: days.period,
				today,
			})
		: undefined;
	const list = useWorkList({
		workspaceSlug,
		question,
		connections: connectionsOf([
			...sites.workspace.activitySources,
			...sites.workspace.workSources,
			...grants,
		]),
	});
	return { level, days, list, sites, loading: workspace === undefined };
}

function connectionsOf(sources: readonly ProviderReference[]) {
	const keys = sources.flatMap((source) =>
		isVisibleReference(source) ? [source.origin.sourceKey] : [],
	);
	return [...new Set(keys)].sort();
}

export type ListLevelRead = ReturnType<typeof useListLevel>;

/** The work that the rows of the list open, in the order of the rows. */
export function listItemIds({ list }: ListLevelRead) {
	return list?.state.status === "ready"
		? list.state.page.content.flatMap(({ id }) => (id === "" ? [] : [id]))
		: [];
}

/**
 * The work behind a number, a lane, a bar or a mark of a chart: its query in words and its rows.
 * For a chart of the overview the rows stand in the detail of that chart, which has its own
 * period. Where the read cannot answer the query, the level shows no rows: a wider list would
 * show work that the query leaves out.
 */
export function WorkListLevel({
	workspaceSlug,
	id,
	at,
	read,
}: {
	workspaceSlug: string;
	/** The text of the level, as the address writes it. */
	id: string;
	at: WorkLevelAt;
	read: ListLevelRead;
}) {
	const { level, days, loading } = read;
	const Body = level.chart === undefined ? DrawerBody : LevelBody;
	return (
		<>
			<ListLevelHeader
				nested={at.nested}
				path={at.path}
				mark={WorkIcon}
				title={listTitle(id)}
				period={level.chart === undefined ? undefined : periodLabel(days.period)}
				loading={loading}
			/>
			<Body>
				<Suspense fallback={<LevelLoading label="Loading work…" />}>
					<WorkListBody workspaceSlug={workspaceSlug} id={id} read={read} />
				</Suspense>
			</Body>
		</>
	);
}
