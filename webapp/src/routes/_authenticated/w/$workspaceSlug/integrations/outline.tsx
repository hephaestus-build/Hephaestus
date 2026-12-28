import { createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";
import { WorkspaceSyncResourcesTable } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import { Section } from "@/components/patterns/page/Section";
import {
	credentialConfirmation,
	useCredentialDraft,
} from "@/routes/_authenticated/-credential-confirmation";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";
import { ServiceFailedEvents } from "./-ServiceFailedEvents";

import { OutlineCollectionsSection } from "@/areas/connections/admin/integrations/outline/OutlineCollectionsSection";
import {
	OutlineConnectCard,
	OUTLINE_HEADING_ID,
} from "@/areas/connections/admin/integrations/outline/OutlineConnectCard";
import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import { WorkspaceSyncStatusHeader } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { useOutlineIntegration } from "@/areas/connections/hooks/use-outline-integration";
import { PageBack, workspaceIntegrationsBackParent } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Skeleton } from "@/components/ui/skeleton";
import { workspaceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/integrations/outline")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: requireWorkspaceAdmin,
	validateSearch: z.object({
		cleanupConnection: z.number().int().positive().optional().catch(undefined),
	}),
	head: workspaceAdminHead("Outline"),
	remountDeps: ({ params }) => params.workspaceSlug,
	// A route's loader is in the entry, so the code that reads the draft loads with the form.
	loader: async (options) => {
		const { credentialLoader } = await import("@/routes/_authenticated/-credential-loader");
		return credentialLoader(options);
	},
	// The page consumes the draft. A cached answer would bring it back on a later visit.
	gcTime: 0,
	component: OutlineIntegrationPage,
});

function OutlineIntegrationPage() {
	const [showSyncDetails, setShowSyncDetails] = useState(false);
	const { workspaceSlug: slug } = Route.useParams();
	const outline = useOutlineIntegration(slug);
	const draft = useCredentialDraft(Route.useLoaderData());
	const [address, setAddress] = useState(draft && "address" in draft ? draft.address : undefined);
	const { error, reset, serverUrl } = outline.credentialWrite;
	const confirmation = credentialConfirmation(
		{
			error,
			reset: () => {
				setAddress(serverUrl);
				reset();
			},
		},
		OUTLINE_HEADING_ID,
		serverUrl === undefined ? undefined : { address: serverUrl },
	);
	const cleanupId = Route.useSearch().cleanupConnection ?? outline.cleanupConnectionId;
	const { connectionId, hasConnection } = outline;
	const notEnabled = outline.connectCardProps.noActionReason === "NOT_ENABLED";

	return (
		<PageLayout>
			<PageHeader
				back={<PageBack parent={workspaceIntegrationsBackParent(slug)} />}
				title="Outline"
				description="Mirror Outline collections so that Hephaestus can use their documents in its answers."
			/>

			{outline.isLoading && <Skeleton className="h-48 w-full" />}

			{outline.connectionsError && (
				<QueryErrorAlert
					error={outline.connectionsError}
					title="We could not load the Outline connection"
					{...outline.connectionsRetry}
				/>
			)}

			{!outline.isLoading && !outline.connectionsError && (
				<>
					{outline.tokenState.status === "error" && (
						<QueryErrorAlert
							error={outline.tokenState.error}
							title="We could not verify the Outline key"
							pending={outline.tokenState.pending}
							onRetry={outline.tokenState.onRetry}
						/>
					)}

					{hasConnection && (
						<WorkspaceConnectionStateNotice
							problem={outline.problem}
							kind="OUTLINE"
							displayName="Outline"
							notEnabled={notEnabled}
						/>
					)}

					{hasConnection && (
						<WorkspaceSyncStatusHeader
							label="Outline"
							notEnabled={notEnabled}
							{...outline.syncStatusHeaderProps}
						/>
					)}

					{confirmation}
					{!confirmation && (
						<OutlineConnectCard
							key={connectionId ?? "new"}
							initialServerUrl={address}
							{...outline.connectCardProps}
							onConnect={(input) => {
								setAddress(undefined);
								outline.connectCardProps.onConnect(input);
							}}
						/>
					)}

					{outline.collectionsProps && <OutlineCollectionsSection {...outline.collectionsProps} />}
					{hasConnection && (
						<Section
							title="Collection sync state"
							fold={
								outline.collectionsProps
									? { open: showSyncDetails, onOpenChange: setShowSyncDetails }
									: undefined
							}
						>
							<WorkspaceSyncResourcesTable {...outline.syncResourcesProps} />
						</Section>
					)}
				</>
			)}

			{hasConnection && <WorkspaceJobHistoryCard {...outline.jobHistoryProps} />}
			{typeof cleanupId === "number" && (
				<WorkspaceProviderResourceCleanups
					key={`${slug}/${cleanupId}`}
					workspaceSlug={slug}
					connectionId={cleanupId}
				/>
			)}
			<ServiceFailedEvents workspaceSlug={slug} provider="OUTLINE" />
		</PageLayout>
	);
}
