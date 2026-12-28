import type { ComponentProps, ReactNode } from "react";

import type { IntegrationKind } from "@/api/types.gen";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import {
	WorkspaceSyncResourcesTable,
	type WorkspaceSyncResourcesTableProps,
} from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";
import { PageBack, workspaceIntegrationsBackParent } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { integrationDetail, integrationPageTitle } from "@/lib/provider/integration-details";

import { ServiceFailedEvents } from "./-ServiceFailedEvents";

export function IntegrationServicePage({
	workspaceSlug,
	provider,
	children,
}: {
	workspaceSlug: string;
	provider: IntegrationKind;
	children: ReactNode;
}) {
	const Icon = getProviderIcon(provider);
	return (
		<PageLayout>
			<PageHeader
				back={<PageBack parent={workspaceIntegrationsBackParent(workspaceSlug)} />}
				title={integrationPageTitle(provider)}
				description={integrationDetail(provider).description}
				status={<Icon className="size-5" aria-hidden />}
			/>
			{children}
			<ServiceFailedEvents workspaceSlug={workspaceSlug} provider={provider} />
		</PageLayout>
	);
}

export function IntegrationResourceSync({
	provider,
	...resources
}: WorkspaceSyncResourcesTableProps & { provider: IntegrationKind }) {
	const { syncTitle: title, resource, changeColumnLabel } = integrationDetail(provider);
	if (title === undefined) {
		return null;
	}
	return (
		<Section title={title}>
			<WorkspaceSyncResourcesTable
				{...resources}
				resourceNoun={resource.one}
				resourceNounPlural={resource.many}
				changeColumnLabel={changeColumnLabel}
			/>
		</Section>
	);
}

export function IntegrationSyncHistory({
	id,
	...history
}: ComponentProps<typeof WorkspaceJobHistoryCard> & { id?: string }) {
	return (
		<section id={id} aria-label="Sync history">
			<WorkspaceJobHistoryCard {...history} />
		</section>
	);
}
