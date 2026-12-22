import { ProviderResourceRemovals } from "@/areas/connections/admin/integrations/ProviderResourceRemovals";
import { useConnectionProviderResourceRemovals } from "@/areas/connections/hooks/use-provider-resource-removals";

/** The key remounts the dialog, page and mutation state when the workspace or connection changes. */
export function WorkspaceProviderRemovals({
	workspaceSlug,
	connectionId,
}: {
	workspaceSlug: string;
	connectionId: number;
}) {
	const removals = useConnectionProviderResourceRemovals({ workspaceSlug, connectionId });
	return <ProviderResourceRemovals {...removals} />;
}
