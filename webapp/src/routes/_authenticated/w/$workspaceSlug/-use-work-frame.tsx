import { getRouteApi } from "@tanstack/react-router";
import type { ComponentType, ReactElement, ReactNode } from "react";

import { periodFromSearch, periodSearch } from "@/areas/work/activity/activity-period";
import type { WorkSearch } from "@/areas/work/activity/activity-search";
import { useImportRefresh } from "@/areas/work/hooks/use-import-refresh";
import { toolKey } from "@/areas/work/work-address";
import { toolFilters, toolSearch } from "@/areas/work/work-pages";
import { WorkFilters } from "@/areas/work/WorkFilters";
import { WorkPage, type WorkPageProps } from "@/areas/work/WorkPage";
import type { WorkFilter } from "@/integrations/define-integration";
import { useSearchState } from "@/lib/search-params";
import { useWorkspaceTools } from "@/lib/workspace-tools";

import type { ToolFilterProps } from "./-facet-status";
import type { ToolWorkParts } from "./-ToolWork";
import { useImportingTools } from "./-use-importing-tools";
import { WorkGroupFilter } from "./-WorkGroupFilter";
import { WorkPersonFilter } from "./-WorkPersonFilter";
import { WorkProjectFilter } from "./-WorkProjectFilter";
import { WorkRepositoryFilter } from "./-WorkRepositoryFilter";
import { WorkTeamFilter } from "./-WorkTeamFilter";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

export type WorkFrameOf = (parts: ToolWorkParts & { notice?: ReactNode }) => ReactElement;

/** Each filter of a tool reads and names its own noun. The tool says which of them it has. */
const TOOL_FILTERS = {
	repository: WorkRepositoryFilter,
	team: WorkTeamFilter,
	project: WorkProjectFilter,
	group: WorkGroupFilter,
} satisfies Record<WorkFilter, ComponentType<ToolFilterProps>>;

const NOBODY: readonly string[] = [];

/** The head and the bar that every tool and both views share. The parts differ by tool. */
export function useWorkFrame({
	title,
	headingId,
}: Pick<WorkPageProps, "title" | "headingId">): WorkFrameOf {
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const change = (patch: Partial<WorkSearch>) => {
		void setSearch((previous) => ({ ...previous, ...patch }), { state: true, replace: true });
	};
	const { tools } = useWorkspaceTools();
	const { workspaceSlug } = Route.useParams();
	useImportRefresh(workspaceSlug, useImportingTools().length > 0);
	const everyone = search.view === "workspace";
	// A tool without a connection only has the work that each member submits, which is their own.
	const namesPeople =
		search.person !== undefined ||
		tools.some(
			({ key, connected }) =>
				connected !== false && (search.tool === undefined || search.tool.includes(toolKey(key))),
		);
	const renderFrame: WorkFrameOf = ({ filters, ...parts }) => (
		<WorkPage
			title={title}
			headingId={headingId}
			tool={{
				tools,
				selected: search.tool,
				onChange: (tool) => change(toolSearch(search, tool)),
			}}
			period={periodFromSearch(search)}
			onPeriodChange={(period) => change(periodSearch(period))}
			{...parts}
			filters={
				<WorkFilters
					tools={tools}
					search={search}
					onChange={change}
					person={
						everyone &&
						namesPeople && (
							<WorkPersonFilter
								workspaceSlug={workspaceSlug}
								selected={search.person ?? NOBODY}
								onChange={(person) =>
									// A role is that of a person, so it leaves with the last one.
									change({ person, role: person === undefined ? undefined : search.role })
								}
							/>
						)
					}
				>
					{filters}
					{toolFilters(search).map((filter) => {
						const Filter = TOOL_FILTERS[filter];
						return (
							<Filter
								key={filter}
								workspaceSlug={workspaceSlug}
								selected={search[filter]}
								onChange={(choices) => change({ [filter]: choices })}
							/>
						);
					})}
				</WorkFilters>
			}
		/>
	);
	return renderFrame;
}
