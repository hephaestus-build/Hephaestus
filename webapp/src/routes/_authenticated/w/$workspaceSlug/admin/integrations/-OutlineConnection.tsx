import { useQuery } from "@tanstack/react-query";
import { useState } from "react";
import {
	credentialConfirmation,
	useCredentialDraft,
} from "@/modules/accounts/signin/credential-confirmation";
import { syncStopped as stopsSync } from "@/modules/context/connections/live-connection";
import { reviewReading } from "@/modules/context/connections/review-reading";
import { workspaceDetailsOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import { retainedRead, type RetainedReadState } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { MissingConnection } from "./-MissingConnection";
import { pauseSetup } from "./-PauseSetup";
import type { ConnectionLevelProps } from "./-RepositoryConnection";
import { ReviewSetup } from "./-ReviewSetup";

import { toolSource } from "@/domain/integrations/tools";
import { connectionName } from "@/modules/context/connections/connection-name";
import { useOutlineIntegration } from "@/modules/context/integrations/outline/connections/use-outline-integration";
import { OUTLINE_HEADING_ID } from "@/modules/context/integrations/outline/connections/WorkspaceOutlineAccess";
import { WorkspaceOutlineConnection } from "@/modules/context/integrations/outline/connections/WorkspaceOutlineConnection";
import { useRefreshWorkspace } from "@/modules/organizations/workspaces/use-workspace-details";

export function OutlineConnection({
	workspaceSlug: slug,
	connectionId: selectedId,
	kind,
	header,
	draft: stored,
	onConnected,
}: ConnectionLevelProps) {
	const refreshWorkspace = useRefreshWorkspace(slug);
	const outline = useOutlineIntegration(slug, {
		connectionId: selectedId,
		onConnected,
		onSyncEnded: refreshWorkspace,
	});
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
	const { connectionId, hasConnection, collections, entry } = outline;
	const workspaceOptions = workspaceDetailsOptions(slug);
	const workspace = useQuery({ ...workspaceOptions, enabled: collections !== undefined });
	useQueryReadRefusal(workspaceOptions.queryKey, workspace.isError, workspace.error);
	const settings = retainedRead(workspace).data;
	const notEnabled = outline.accessProps.noActionReason === "NOT_ENABLED";
	const syncStopped = stopsSync(entry);

	let state: RetainedReadState = { status: "ready" };
	if (outline.isLoading) {
		state = { status: "loading" };
	} else if (outline.connectionsError) {
		state = { status: "error", error: outline.connectionsError, ...outline.connectionsRetry };
	}

	const ready = state.status === "ready";

	if (outline.selectionMissing) {
		return <MissingConnection workspaceSlug={slug} connectionId={selectedId} header={header} />;
	}

	return (
		<WorkspaceOutlineConnection
			level={header}
			tool={toolSource(kind)}
			account={entry?.connectionId !== undefined && connectionName(entry.reference)}
			state={state}
			notice={
				ready && hasConnection && entry
					? { problem: outline.problem, entry, notEnabled }
					: undefined
			}
			status={
				ready && hasConnection && entry?.noActionReason !== "APP_UNAVAILABLE"
					? { label: toolSource(kind).name, notEnabled, ...outline.syncStatusHeaderProps }
					: undefined
			}
			syncStopped={syncStopped}
			access={
				ready
					? {
							...outline.accessProps,
							initialServerUrl: address,
							onConnect: (input) => {
								setAddress(undefined);
								outline.accessProps.onConnect(input);
							},
						}
					: undefined
			}
			confirmation={ready ? confirmation : undefined}
			collections={ready ? collections : undefined}
			reviews={
				ready &&
				collections &&
				settings &&
				connectionId !== undefined && (
					<ReviewSetup
						workspaceSlug={slug}
						connectionId={connectionId}
						source="Outline"
						reviewsEnabled={settings.practicesEnabled}
						reading={syncStopped ? "stopped" : reviewReading(collections)}
					/>
				)
			}
			history={hasConnection ? outline.jobHistoryProps : undefined}
			pause={ready && pauseSetup(slug, entry, toolSource(kind).name)}
			disconnect={ready ? outline.disconnectProps : undefined}
			cleanup={
				typeof cleanupId === "number" && (
					<WorkspaceProviderResourceCleanups
						key={`${slug}/${cleanupId}`}
						workspaceSlug={slug}
						connectionId={cleanupId}
					/>
				)
			}
		/>
	);
}
