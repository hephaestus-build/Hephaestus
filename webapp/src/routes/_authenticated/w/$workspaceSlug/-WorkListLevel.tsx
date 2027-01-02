import { getRouteApi, lazyRouteComponent } from "@tanstack/react-router";
import { Suspense } from "react";

import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { WorkIcon } from "@/components/icons/concept-icons";
import { LevelLoading } from "@/components/patterns/status/LevelStates";
import { DrawerBody } from "@/components/ui/drawer";
import { typeOfReference, workTypeOfKind } from "@/domain/integrations/registry";
import { itemLevel, type WorkLevel } from "@/domain/items/levels/level-kinds";
import { LevelBody } from "@/domain/items/levels/LevelBody";
import { ListLevelHeader } from "@/domain/items/levels/ListLevelHeader";
import { useNow } from "@/lib/hooks/use-now";
import {
	type ActivityPeriod,
	periodLabel,
} from "@/modules/context/queries/activity/activity-period";
import type { WorkLevelAt } from "@/modules/context/queries/levels/WorkLevelStack";
import { chartDays, chartLevelOf } from "@/modules/context/queries/overview/chart-level";
import { chartTitle } from "@/modules/context/queries/overview/overview-order";
import { useWorkList } from "@/modules/context/queries/work/use-work-list";
import { workQuestion } from "@/modules/context/queries/work/work-question";

import { useWorkConnections } from "./-use-work-connections";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

// The charts and the table load when a list level opens, not with the page.
const WorkListBody = lazyRouteComponent(async () => import("./-WorkListBody"), "WorkListBody");

/**
 * A list level in words: the types that its query names, as their tools call them, else the
 * title of its chart.
 */
export function listTitle(id: string) {
	const { chart, query } = chartLevelOf(id);
	const types = (query.type ?? []).flatMap((key) => workTypeOfKind(key)?.label ?? []);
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
	const { workspaces } = useActiveWorkspaceSlug();
	const today = new Date(useNow());
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const open = stack.find(({ kind }) => kind === "list");
	const level = chartLevelOf(open?.id ?? "");
	const days =
		level.chart === undefined
			? { named: undefined, period: pagePeriod }
			: chartDays(level, pagePeriod, today);
	const listed =
		open !== undefined &&
		workspace !== undefined &&
		// The numbers of a chart are not all work. Its rows are those of a type it names.
		(level.chart === undefined || level.query.type !== undefined);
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
		connections: (useWorkConnections(workspaceSlug) ?? []).map(({ sourceKey }) => sourceKey),
	});
	return { level, days, list, workspace, loading: workspace === undefined };
}

export type ListLevelRead = ReturnType<typeof useListLevel>;

/** The work that the rows of the list open, in the order of the rows. */
export function listItems({ list }: ListLevelRead) {
	return list?.state.status === "ready"
		? list.state.page.content.flatMap(({ id, reference }) =>
				id === "" ? [] : [itemLevel(id, typeOfReference(reference))],
			)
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
