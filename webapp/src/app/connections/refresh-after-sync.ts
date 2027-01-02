import type { QueryClient } from "@tanstack/react-query";
import { connectionProjectsKey } from "@/modules/context/integrations/gitlab/connections/use-connection-projects";

/** A sync of one group leaves the project lists of the other groups alone. */
export function refreshAfterSync(
	client: QueryClient,
	workspaceSlug: string,
	refresh: () => Promise<void>,
) {
	return async (connectionId: number) => {
		void client.invalidateQueries({
			queryKey: connectionProjectsKey({ workspaceSlug, connectionId }),
		});
		await refresh();
	};
}
