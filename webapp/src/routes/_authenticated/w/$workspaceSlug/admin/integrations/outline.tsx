import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";
import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import {
	useCredentialConfirmation,
	useSignInDraft,
} from "@/routes/_authenticated/-credential-confirmation";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";

import { OutlineCollectionsSection } from "@/areas/connections/admin/integrations/outline/OutlineCollectionsSection";
import { OutlineConnectCard } from "@/areas/connections/admin/integrations/outline/OutlineConnectCard";
import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import { WorkspaceIntegrationCardHeading } from "@/areas/connections/admin/integrations/WorkspaceIntegrationCardHeading";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import { WorkspaceSyncResourcesTable } from "@/areas/connections/admin/integrations/WorkspaceSyncResourcesTable";
import { WorkspaceSyncStatusHeader } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { useOutlineIntegration } from "@/areas/connections/hooks/use-outline-integration";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { OutlineIcon } from "@/components/icons/brand";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { Card, CardContent, CardHeader } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import { workspaceAdminHead } from "@/lib/page-title";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/integrations/outline")(
	{
		validateSearch: z.object({
			cleanupConnection: z.number().int().positive().optional().catch(undefined),
		}),
		head: workspaceAdminHead("Outline"),
		remountDeps: ({ params }) => params.workspaceSlug,
		component: OutlineIntegrationPage,
	},
);

const outlineAddress = z
	.string()
	.max(512)
	.refine((address) => {
		if (!URL.canParse(address)) {
			return false;
		}
		const url = new URL(address);
		return url.protocol === "https:" && !url.username && !url.password && !url.search && !url.hash;
	});

function OutlineIntegrationPage() {
	const { workspaceSlug: slug } = Route.useParams();
	const outline = useOutlineIntegration(slug);
	const address = useSignInDraft(`outline:${slug}`, outlineAddress);
	const { serverUrl } = outline.credentialWrite;
	const confirmation = useCredentialConfirmation(
		{
			error: outline.credentialWrite.error,
			reset: () => {
				address.setDraft(serverUrl);
				outline.credentialWrite.reset();
			},
		},
		() => {
			if (serverUrl !== undefined) {
				address.save(serverUrl);
			}
		},
	);
	const cleanupId = Route.useSearch().cleanupConnection ?? outline.cleanupConnectionId;
	const { connectionId, hasConnection } = outline;
	const notEnabled = outline.connectCardProps.noActionReason === "NOT_ENABLED";

	return (
		<PageLayout>
			<PageHeader
				icon={<OutlineIcon className="size-6" />}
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

					{hasConnection && (
						<Card>
							<CardHeader>
								<WorkspaceIntegrationCardHeading>
									Collection sync state
								</WorkspaceIntegrationCardHeading>
							</CardHeader>
							<CardContent>
								<WorkspaceSyncResourcesTable {...outline.syncResourcesProps} />
							</CardContent>
						</Card>
					)}

					<ConfirmAccessDialog {...confirmation} />
					{!confirmation.open && (
						<OutlineConnectCard
							key={connectionId ?? "new"}
							initialServerUrl={address.draft}
							{...outline.connectCardProps}
							onConnect={(input) => {
								address.setDraft(undefined);
								outline.connectCardProps.onConnect(input);
							}}
						/>
					)}

					{outline.collectionsProps && <OutlineCollectionsSection {...outline.collectionsProps} />}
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
		</PageLayout>
	);
}
