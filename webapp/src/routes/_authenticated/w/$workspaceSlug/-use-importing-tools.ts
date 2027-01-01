import { getRouteApi } from "@tanstack/react-router";

import { toolKey } from "@/areas/context/items/work-address";
import { isFirstImport, useWorkspaceTools } from "@/domain/workspaces/workspace-tools";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/** The names of the tools of the page whose first import still runs. */
export function useImportingTools(): readonly string[] {
	const { tool } = Route.useSearch();
	const { tools } = useWorkspaceTools();
	return tools
		.filter(
			(candidate) =>
				isFirstImport(candidate) && (tool === undefined || tool.includes(toolKey(candidate.key))),
		)
		.map(({ name }) => name);
}
