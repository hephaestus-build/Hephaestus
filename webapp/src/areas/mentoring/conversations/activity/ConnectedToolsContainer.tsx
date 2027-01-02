import { useQuery } from "@tanstack/react-query";

import { listToolsOptions } from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";

import { ConnectedTools } from "./ConnectedTools";
import { PERSONAL_READ } from "./personal-read";

export function ConnectedToolsContainer({ workspaceSlug }: { workspaceSlug: string }) {
	const path = { workspaceSlug };
	const tools = useQuery({ ...listToolsOptions({ path }), ...PERSONAL_READ });
	return (
		<ConnectedTools
			state={panelState(tools, (data) => ({
				status: "ready" as const,
				tools: data.filter((tool) => tool.connected === true),
			}))}
		/>
	);
}
