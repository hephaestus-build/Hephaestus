import { WorkspaceConnectionCleanups } from "@/areas/context/connections/admin/integrations/WorkspaceConnectionCleanups";
import { useConnectionProviderResourceCleanups } from "@/areas/context/connections/hooks/use-provider-resource-cleanup";

/** The key remounts the dialog, page and mutation state when the workspace or connection changes. */
export function WorkspaceProviderResourceCleanups({
	workspaceSlug,
	connectionId,
}: {
	workspaceSlug: string;
	connectionId: number;
}) {
	const cleanups = useConnectionProviderResourceCleanups({ workspaceSlug, connectionId });
	return <WorkspaceConnectionCleanups {...cleanups} />;
}
