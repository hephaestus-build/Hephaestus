import type { QueryClient } from "@tanstack/react-query";

import { connectionPeopleOptions } from "@/modules/context/actions/scm/connection-people-cache";
import { connectionProjectsKey } from "@/modules/context/integrations/gitlab/connections/use-connection-projects";
import { membersOptions } from "@/modules/organizations/workspaces/workspace-cache";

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
		// People join and leave with a sync, so the numbers beside the switch are old.
		void client.invalidateQueries({
			queryKey: connectionPeopleOptions(workspaceSlug, connectionId).queryKey,
		});
		void client.invalidateQueries({ queryKey: membersOptions(workspaceSlug).queryKey });
		await refresh();
	};
}
