import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

import { ProviderResourceCleanups } from "@/areas/context/connections/admin/integrations/ProviderResourceCleanups";
import { useInstanceProviderResourceCleanups } from "@/areas/context/connections/hooks/use-provider-resource-cleanup";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { instanceAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/admin/provider-resource-cleanup")({
	head: instanceAdminHead(PAGE_LABELS["provider-resource-cleanup"]),
	component: AdminProviderResourceCleanupsPage,
});

function AdminProviderResourceCleanupsPage() {
	const cleanups = useInstanceProviderResourceCleanups();
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["provider-resource-cleanup"]}
				description="Check which webhooks and permissions Hephaestus still needs to remove from providers, including those from deleted connections."
			/>
			<ProviderResourceCleanups {...cleanups} />
		</PageLayout>
	);
}
