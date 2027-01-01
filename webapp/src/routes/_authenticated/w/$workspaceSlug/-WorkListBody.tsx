import { getRouteApi } from "@tanstack/react-router";

import { chartLevelId, chartLevelOf } from "@/areas/context/queries/chart-level";
import { useChartDetail } from "@/areas/context/queries/hooks/use-chart-detail";
import type { ChartPeriod } from "@/areas/context/queries/overview/chart-detail";
import { ChartDetail } from "@/areas/context/queries/overview/ChartDetail";
import { narrow } from "@/areas/context/queries/work-address";
import { WorkList } from "@/areas/context/queries/WorkList";
import { detailStackKey, stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { itemLevel, listLevel } from "@/integrations/levels/level-kinds";
import { LevelBlock } from "@/integrations/levels/LevelBody";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { useSearchState } from "@/lib/search-params";

import { useImportingTools } from "./-use-importing-tools";
import { useWorkConnections } from "./-use-work-connections";
import type { ListLevelRead } from "./-WorkListLevel";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/**
 * What a list level shows under its header: the rows of its query, and for a chart of the
 * overview the detail of that chart with the rows in it. It loads when a list level opens, so a
 * page with no open level does not carry the charts and the table.
 */
export function WorkListBody({
	workspaceSlug,
	id,
	read: { level, days, list },
}: {
	workspaceSlug: string;
	/** The text of the level, as the address writes it. */
	id: string;
	read: ListLevelRead;
}) {
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const importing = useImportingTools();
	const connections = useWorkConnections(workspaceSlug) ?? [];
	const chart = useChartDetail({ workspaceSlug, search, level, period: days.period, connections });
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
			<WorkList
				{...list}
				importing={importing}
				itemLink={(itemId, type) => <WorkLevelLink level={itemLevel(itemId, type)} />}
			/>
		);
	if (chart === undefined) {
		return rows;
	}
	return (
		<ChartDetail
			state={chart}
			period={days.named}
			onPeriodChange={changePeriod}
			markLink={(patch) => (
				<WorkLevelLink
					level={listLevel(chartLevelId({ ...named, query: narrow(named.query, patch) }))}
				/>
			)}
			items={rows === undefined ? undefined : <LevelBlock title="Work">{rows}</LevelBlock>}
		/>
	);
}
