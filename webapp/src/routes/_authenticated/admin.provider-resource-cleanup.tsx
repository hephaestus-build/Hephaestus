import { createFileRoute } from "@tanstack/react-router";
import { ShieldAlertIcon } from "lucide-react";

import { ProviderResourceCleanups } from "@/areas/connections/admin/integrations/ProviderResourceCleanups";
import { useInstanceProviderResourceCleanups } from "@/areas/connections/hooks/use-provider-resource-cleanup";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { instanceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/admin/provider-resource-cleanup")({
	head: instanceAdminHead("Provider resource cleanup"),
	component: AdminProviderResourceCleanupsPage,
});

function AdminProviderResourceCleanupsPage() {
	const cleanups = useInstanceProviderResourceCleanups();
	return (
		<PageLayout>
			<PageHeader
				icon={<ShieldAlertIcon />}
				title="Provider resource cleanup"
				description="Hephaestus removes the webhooks and access that it created at a provider and no longer needs. Review the removals that are not finished, also of connections that no longer exist."
			/>
			<ProviderResourceCleanups {...cleanups} />
		</PageLayout>
	);
}
