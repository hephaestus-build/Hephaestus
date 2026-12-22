import { createFileRoute } from "@tanstack/react-router";
import { ShieldAlertIcon } from "lucide-react";

import { ProviderResourceRemovals } from "@/areas/connections/admin/integrations/ProviderResourceRemovals";
import { useInstanceProviderResourceRemovals } from "@/areas/connections/hooks/use-provider-resource-removals";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { instanceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/admin/provider-removals")({
	head: instanceAdminHead("Provider removals"),
	component: AdminProviderRemovalsPage,
});

function AdminProviderRemovalsPage() {
	const removals = useInstanceProviderResourceRemovals();
	return (
		<PageLayout>
			<PageHeader
				icon={<ShieldAlertIcon />}
				title="Provider removals"
				description="Review unresolved removals, including resources whose connection no longer exists."
			/>
			<ProviderResourceRemovals {...removals} />
		</PageLayout>
	);
}
