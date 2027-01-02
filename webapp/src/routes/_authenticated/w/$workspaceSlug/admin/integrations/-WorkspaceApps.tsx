import { IntegrationAppsContainer } from "@/modules/accounts/clients/IntegrationAppsContainer";
import { connectionCatalog } from "@/modules/context/connections/connection-cache";
import { workspaceApps } from "@/modules/context/connections/workspace-apps-cache";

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
