import { getRouteApi } from "@tanstack/react-router";
import type { ReactElement, ReactNode } from "react";

import { periodFromSearch, periodSearch } from "@/areas/work/activity/activity-period";
import type { WorkSearch } from "@/areas/work/activity/activity-search";
import { toolSearch } from "@/areas/work/work-pages";
import { WorkPage, type WorkPageProps } from "@/areas/work/WorkPage";
import { useSearchState } from "@/lib/search-params";
import { useWorkspaceTools } from "@/lib/workspace-tools";

import type { ToolWorkParts } from "./-ToolWork";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

export type WorkFrameOf = (parts: ToolWorkParts & { notice?: ReactNode }) => ReactElement;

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
	const renderFrame: WorkFrameOf = (parts) => (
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
		/>
	);
	return renderFrame;
}
