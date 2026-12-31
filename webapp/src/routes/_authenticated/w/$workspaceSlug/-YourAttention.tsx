import { getRouteApi } from "@tanstack/react-router";

import { useWorkAttention } from "@/areas/work/hooks/use-work-attention";
import { filterText } from "@/areas/work/work-address";
import { ATTENTION } from "@/areas/work/work-attention";
import { queryOf } from "@/areas/work/work-pages";
import { WorkAttention } from "@/areas/work/WorkAttention";
import { itemLevel, listLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";

import { useImportingTools } from "./-use-importing-tools";
import { useWorkConnections } from "./-use-work-connections";

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/** "Needs your attention" of the page, for the tools that the page shows. */
export function YourAttention({ workspaceSlug }: { workspaceSlug: string }) {
	const connections = useWorkConnections(workspaceSlug);
	const importing = useImportingTools().length > 0;
	const { tool } = queryOf(Route.useSearch());
	const state = useWorkAttention({
		workspaceSlug,
		tool,
		connections: (connections ?? []).map(({ sourceKey }) => sourceKey),
		enabled: connections !== undefined,
	});
	return (
		<WorkAttention
			state={state}
			importing={importing}
			itemLink={(id, type) => <WorkLevelLink level={itemLevel(id, type)} />}
			partLink={(part) => (
				<WorkLevelLink level={listLevel(filterText({ ...ATTENTION[part], tool }))} />
			)}
		/>
	);
}
