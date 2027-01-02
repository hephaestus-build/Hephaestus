import { getRouteApi } from "@tanstack/react-router";
import type { ComponentType } from "react";

import { periodFromSearch, periodSearch } from "@/areas/context/items/activity/activity-period";
import type { WorkSearch } from "@/areas/context/items/activity/activity-search";
import { RepositoryFilterContainer } from "@/areas/context/items/github/RepositoryFilterContainer";
import { TeamFilterContainer } from "@/areas/context/items/github/TeamFilterContainer";
import { GroupFilterContainer } from "@/areas/context/items/gitlab/GroupFilterContainer";
import { ProjectFilterContainer } from "@/areas/context/items/gitlab/ProjectFilterContainer";
import { useImportRefresh } from "@/areas/context/items/hooks/use-import-refresh";
import type { ToolFilterProps } from "@/areas/context/items/tool-filter";
import type { WorkFrameOf } from "@/areas/context/items/tool-work";
import { toolKey } from "@/areas/context/items/work-address";
import { toolFilters, toolSearch } from "@/areas/context/items/work-pages";
import { WorkPage, type WorkPageProps } from "@/areas/context/items/WorkPage";
import type { WorkFilter } from "@/domain/integrations/contract/define-integration";
import { useWorkspaceTools } from "@/domain/workspaces/workspace-tools";
import { useSearchState } from "@/lib/search-params";

import { useImportingTools } from "./-use-importing-tools";
import { WorkPersonFilter } from "./-WorkPersonFilter";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/** Each filter of a tool reads and names its own noun. The tool says which of them it has. */
const TOOL_FILTERS = {
	repository: RepositoryFilterContainer,
	team: TeamFilterContainer,
	project: ProjectFilterContainer,
	group: GroupFilterContainer,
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
				<>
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
					{everyone && namesPeople && (
						<WorkPersonFilter
							workspaceSlug={workspaceSlug}
							selected={search.person ?? NOBODY}
							onChange={(person) =>
								// A role is that of a person, so it leaves with the last one.
								change({ person, role: person === undefined ? undefined : search.role })
							}
						/>
					)}
				</>
			}
		/>
	);
	return renderFrame;
}
