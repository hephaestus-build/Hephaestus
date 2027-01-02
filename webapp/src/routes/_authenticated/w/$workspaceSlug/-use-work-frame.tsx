import { getRouteApi } from "@tanstack/react-router";
import type { ComponentType } from "react";

import type { WorkFilter } from "@/domain/integrations/contract/define-integration";
import { useSearchState } from "@/lib/search-params";
import { useWorkspaceTools } from "@/modules/context/connections/workspace-tools";
import { RepositoryFilterContainer } from "@/modules/context/integrations/github/work/RepositoryFilterContainer";
import { TeamFilterContainer } from "@/modules/context/integrations/github/work/TeamFilterContainer";
import { GroupFilterContainer } from "@/modules/context/integrations/gitlab/work/GroupFilterContainer";
import { ProjectFilterContainer } from "@/modules/context/integrations/gitlab/work/ProjectFilterContainer";
import { periodFromSearch, periodSearch } from "@/modules/context/queries/activity/activity-period";
import type { WorkSearch } from "@/modules/context/queries/activity/activity-search";
import type { ToolFilterProps } from "@/modules/context/queries/work/tool-filter";
import type { WorkFrameOf } from "@/modules/context/queries/work/tool-work";
import { useImportRefresh } from "@/modules/context/queries/work/use-import-refresh";
import { toolKey } from "@/modules/context/queries/work/work-address";
import { toolFilters, toolSearch } from "@/modules/context/queries/work/work-pages";
import { WorkPage, type WorkPageProps } from "@/modules/context/queries/work/WorkPage";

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
