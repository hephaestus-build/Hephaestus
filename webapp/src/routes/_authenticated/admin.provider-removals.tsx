import { createFileRoute } from "@tanstack/react-router";
import { ShieldAlertIcon } from "lucide-react";

import { ProviderResourceRepairs } from "@/areas/connections/admin/integrations/ProviderResourceRepairs";
import { useInstanceProviderResourceRepairs } from "@/areas/connections/hooks/use-provider-resource-repairs";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { instanceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/admin/provider-removals")({
	head: instanceAdminHead("Provider removals"),
	component: AdminProviderRemovalsPage,
});

function AdminProviderRemovalsPage() {
	const repairs = useInstanceProviderResourceRepairs();
	return (
		<PageLayout>
			<PageHeader
				icon={<ShieldAlertIcon />}
				title="Provider removals"
				description="Review unresolved removals, including resources whose connection no longer exists."
			/>
			<ProviderResourceRepairs {...repairs} />
		</PageLayout>
	);
}
