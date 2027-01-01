import { getRouteApi } from "@tanstack/react-router";

import { useWorkAttention } from "@/areas/context/items/hooks/use-work-attention";
import { filterText } from "@/areas/context/items/work-address";
import { ATTENTION } from "@/areas/context/items/work-attention";
import { queryOf } from "@/areas/context/items/work-pages";
import { WorkAttention } from "@/areas/context/items/WorkAttention";
import { itemLevel, listLevel } from "@/domain/items/levels/level-kinds";
import { WorkLevelLink } from "@/domain/items/levels/WorkLevelLink";

import { useImportingTools } from "./-use-importing-tools";
import { useWorkConnections } from "./-use-work-connections";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/** "Needs your attention" of the page, for the tool and its parts that the bar of the page names. */
export function YourAttention({ workspaceSlug }: { workspaceSlug: string }) {
	const connections = useWorkConnections(workspaceSlug);
	const importing = useImportingTools().length > 0;
	const { tool, repository, team, project, group } = queryOf(Route.useSearch());
	const filters = { tool, repository, team, project, group };
	const state = useWorkAttention({
		workspaceSlug,
		filters,
		connections: (connections ?? []).map(({ sourceKey }) => sourceKey),
		enabled: connections !== undefined,
	});
	return (
		<WorkAttention
			state={state}
			importing={importing}
			itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
			partLink={(part) => (
				<WorkLevelLink level={listLevel(filterText({ ...filters, ...ATTENTION[part] }))} />
			)}
		/>
	);
}
