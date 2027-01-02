import { useConnectionProviderResourceCleanups } from "@/modules/context/connections/use-provider-resource-cleanup";
import { WorkspaceConnectionCleanups } from "@/modules/context/connections/WorkspaceConnectionCleanups";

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
