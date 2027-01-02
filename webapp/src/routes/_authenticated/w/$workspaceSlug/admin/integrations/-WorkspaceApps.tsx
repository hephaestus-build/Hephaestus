import { connectionCatalog } from "@/areas/context/connections/hooks/connection-cache";
import { workspaceApps } from "@/areas/context/connections/hooks/workspace-apps-cache";
import { IntegrationAppsContainer } from "@/modules/accounts/clients/IntegrationAppsContainer";

/** The apps that only this workspace uses. */
export function WorkspaceApps({ workspaceSlug }: { workspaceSlug: string }) {
	return (
		<IntegrationAppsContainer
			scope="workspace"
			{...workspaceApps(workspaceSlug)}
			alsoShownBy={connectionCatalog(workspaceSlug).queryKey}
		/>
	);
}
