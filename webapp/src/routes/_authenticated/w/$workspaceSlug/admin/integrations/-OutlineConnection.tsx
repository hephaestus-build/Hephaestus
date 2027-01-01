import { useQuery } from "@tanstack/react-query";
import { PlusIcon } from "lucide-react";
import { useState } from "react";
import { getWorkspaceOptions } from "@/api/@tanstack/react-query.gen";
import { reviewReading } from "@/areas/connections/lib/review-reading";
import {
	credentialConfirmation,
	useCredentialDraft,
} from "@/routes/_authenticated/-credential-confirmation";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { MissingConnection } from "./-MissingConnection";
import type { ConnectionLevelProps } from "./-RepositoryConnection";
import { ReviewSetup } from "./-ReviewSetup";

import { connectionName } from "@/areas/connections/admin/integrations/connection-name";
import { AddCollectionDialog } from "@/areas/connections/admin/integrations/outline/AddCollectionDialog";
import {
	OutlineConnectCard,
	OUTLINE_HEADING_ID,
} from "@/areas/connections/admin/integrations/outline/OutlineConnectCard";
import { WorkspaceConnectionEntries } from "@/areas/connections/admin/integrations/WorkspaceConnectionEntries";
import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import { WorkspaceJobHistoryCard } from "@/areas/connections/admin/integrations/WorkspaceJobHistoryCard";
import { WorkspaceSyncStatusHeader } from "@/areas/connections/admin/integrations/WorkspaceSyncStatusHeader";
import { useOutlineIntegration } from "@/areas/connections/hooks/use-outline-integration";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { DrawerBody } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";

const COLLECTION = { one: "collection", many: "collections" };

export function OutlineConnection({
	workspaceSlug: slug,
	connectionId: selectedId,
	name,
	header,
	draft: stored,
	onConnected,
}: ConnectionLevelProps) {
	const outline = useOutlineIntegration(slug, { connectionId: selectedId, onConnected });
	const draft = useCredentialDraft(stored);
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
	const cleanupId = outline.cleanupConnectionId ?? selectedId;
	const { connectionId, hasConnection, collections } = outline;
	const workspaceOptions = getWorkspaceOptions({ path: { workspaceSlug: slug } });
	const workspace = useQuery({ ...workspaceOptions, enabled: collections !== undefined });
	useQueryReadRefusal(workspaceOptions.queryKey, workspace.isError, workspace.error);
	const settings = retainedRead(workspace).data;
	const notEnabled = outline.connectCardProps.noActionReason === "NOT_ENABLED";

	if (outline.selectionMissing) {
		return <MissingConnection workspaceSlug={slug} connectionId={selectedId} header={header} />;
	}

	return (
		<>
			<LevelHeader
				{...header}
				current={name}
				title={outline.entry?.connectionId !== undefined && connectionName(outline.entry.reference)}
			/>
			<DrawerBody className="space-y-6">
				{outline.isLoading && <Skeleton className="h-48 w-full" />}

				{outline.connectionsError && (
					<QueryErrorAlert
						error={outline.connectionsError}
						title={`Couldn’t load the ${name} connection`}
						{...outline.connectionsRetry}
					/>
				)}

				{!outline.isLoading && !outline.connectionsError && (
					<>
						{outline.tokenState.status === "error" && (
							<QueryErrorAlert
								error={outline.tokenState.error}
								title={`Couldn’t verify the ${name} API key`}
								pending={outline.tokenState.pending}
								onRetry={outline.tokenState.onRetry}
							/>
						)}

						{hasConnection && outline.entry && (
							<WorkspaceConnectionStateNotice
								problem={outline.problem}
								entry={outline.entry}
								notEnabled={notEnabled}
							/>
						)}

						{hasConnection && outline.entry?.noActionReason !== "APP_UNAVAILABLE" && (
							<WorkspaceSyncStatusHeader
								label={name}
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

						{collections && (
							<>
								<WorkspaceConnectionEntries
									noun={COLLECTION}
									tool={name}
									state={collections.state}
									entries={collections.collections}
									add={
										<Button size="sm" onClick={() => collections.onAddOpenChange(true)}>
											<PlusIcon data-icon="inline-start" />
											Add collections
										</Button>
									}
									pendingId={collections.pendingId}
									onPause={collections.onPause}
									onResume={collections.onResume}
									ending={
										collections.endingId === undefined
											? undefined
											: { nativeId: collections.endingId, state: collections.ending }
									}
									onEndingChange={collections.onEndingChange}
									onEnd={collections.onEnd}
								/>
								{settings && connectionId !== undefined && (
									<ReviewSetup
										workspaceSlug={slug}
										connectionId={connectionId}
										source="Outline"
										reviewsEnabled={settings.practicesEnabled}
										reading={reviewReading(collections)}
									/>
								)}
								<AddCollectionDialog
									candidates={collections.available}
									open={collections.addOpen}
									onOpenChange={collections.onAddOpenChange}
									onInclude={collections.onInclude}
								/>
							</>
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
			</DrawerBody>
		</>
	);
}
