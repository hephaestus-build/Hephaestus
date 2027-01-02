import { createFileRoute } from "@tanstack/react-router";

import { createQueryKey } from "@/api/@tanstack/react-query.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { InstallationAppsContainer } from "@/modules/accounts/clients/InstallationAppsContainer";
import { OrganizationAppsContainer } from "@/modules/accounts/clients/OrganizationAppsContainer";
import { organizationAdminHead } from "@/modules/platform/navigation/shared/page-title";

export const Route = createFileRoute("/_authenticated/admin/integration-apps")({
	head: organizationAdminHead(PAGE_LABELS["organization-apps"]),
	component: OrganizationAppsPage,
});

function OrganizationAppsPage() {
	return (
		<PageLayout width="sections">
			<PageHeader
				title={PAGE_LABELS["organization-apps"]}
				description="Choose which apps the workspaces in this organization can use."
			/>
			<InstallationAppsContainer alsoShownBy={createQueryKey("getIntegrationCatalog")} />
			<OrganizationAppsContainer />
		</PageLayout>
	);
}
