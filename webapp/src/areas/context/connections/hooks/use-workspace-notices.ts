import { useQuery } from "@tanstack/react-query";
import { listWorkspaceNoticesOptions } from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";

export function useWorkspaceNotices(workspaceSlug: string) {
	const noticesQuery = useQuery(listWorkspaceNoticesOptions({ path: { workspaceSlug } }));
	return panelState(noticesQuery, (items) => ({ status: "ready" as const, notices: items }));
}
