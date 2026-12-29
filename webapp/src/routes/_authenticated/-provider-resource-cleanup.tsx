import { Navigate } from "@tanstack/react-router";
import { ProviderResourceCleanups } from "@/areas/connections/admin/integrations/ProviderResourceCleanups";
import { useConnectionProviderResourceCleanups } from "@/areas/connections/hooks/use-provider-resource-cleanup";
import { PageBack, workspaceIntegrationsBackParent } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";

/** The key remounts the dialog, page and mutation state when the workspace or connection changes. */
export function WorkspaceProviderResourceCleanups({
	workspaceSlug,
	connectionId,
}: {
	workspaceSlug: string;
	connectionId: number;
}) {
	const cleanups = useConnectionProviderResourceCleanups({ workspaceSlug, connectionId });
	return <ProviderResourceCleanups {...cleanups} />;
}

/** A cleanup can outlive the connection that left the catalog. */
export function MissingConnection({
	workspaceSlug,
	cleanupConnection,
}: {
	workspaceSlug: string;
	cleanupConnection?: number;
}) {
	if (cleanupConnection === undefined) {
		return (
			<Navigate to="/w/$workspaceSlug/admin/integrations" params={{ workspaceSlug }} replace />
		);
	}
	return (
		<PageLayout>
			<PageHeader
				back={<PageBack parent={workspaceIntegrationsBackParent(workspaceSlug)} />}
				title="Resource cleanup"
			/>
			<WorkspaceProviderResourceCleanups
				key={cleanupConnection}
				workspaceSlug={workspaceSlug}
				connectionId={cleanupConnection}
			/>
		</PageLayout>
	);
}
