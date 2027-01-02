import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import type { IntegrationCatalogEntry } from "@/api/types.gen";
import { connectionName } from "@/areas/context/connections/admin/integrations/connection-name";
import {
	FIGMA_HEADING_ID,
	type WorkspaceFigmaAccessProps,
} from "@/areas/context/connections/admin/integrations/WorkspaceFigmaAccess";
import {
	FIGMA_INCLUDE_ID,
	WorkspaceFigmaConnection,
} from "@/areas/context/connections/admin/integrations/WorkspaceFigmaConnection";
import { connectionCatalog } from "@/areas/context/connections/hooks/connection-cache";
import {
	startConnection,
	endConnection,
} from "@/areas/context/connections/hooks/connection-changes-cache";
import { useFigmaFiles } from "@/areas/context/connections/hooks/use-figma-files";
import { disconnectTargetOf } from "@/areas/context/connections/lib/disconnect-target";
import {
	selectedConnection,
	syncStopped as stopsSync,
} from "@/areas/context/connections/lib/live-connection";
import { toolSource } from "@/domain/integrations/tools";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import {
	credentialConfirmation,
	useCredentialDraft,
} from "@/modules/accounts/signin/credential-confirmation";
import { workspaceDetailsOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import {
	retainedRead,
	retainedReadFailure,
	type RetainedReadState,
} from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { MissingConnection } from "./-MissingConnection";
import { pauseSetup } from "./-PauseSetup";
import type { ConnectionLevelProps } from "./-RepositoryConnection";
import { ReviewSetup } from "./-ReviewSetup";

/** A stored selection was readable when the admin included it. Only a failed list cannot say so. */
function reviewReading(state: RetainedReadState, count: number, syncStopped: boolean) {
	if (syncStopped) {
		return "stopped";
	}
	if (state.status === "loading") {
		return "loading";
	}
	if (retainedReadFailure(state)) {
		return "unavailable";
	}
	return count === 0 ? "empty" : "ready";
}

export function FigmaConnection({
	workspaceSlug,
	connectionId: requested,
	kind,
	header,
	draft,
}: ConnectionLevelProps) {
	const stored = useCredentialDraft(draft);
	const client = useQueryClient();
	const options = connectionCatalog(workspaceSlug);
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const catalog = retainedRead(query);
	const entry = selectedConnection(catalog.data, requested, (row) => row.kind === "FIGMA");
	const active = entry?.connectionState === "ACTIVE";
	const notEnabled = entry?.noActionReason === "NOT_ENABLED";
	// The server refuses each action on a connection whose app or integration is turned off.
	const usable = active && !notEnabled && entry.noActionReason !== "APP_UNAVAILABLE";
	const connectionId = usable ? entry.connectionId : undefined;
	const syncStopped = stopsSync(entry);
	const files = useFigmaFiles(
		workspaceSlug,
		connectionId,
		stored && "scope" in stored ? stored : undefined,
	);
	const workspaceOptions = workspaceDetailsOptions(workspaceSlug);
	const workspace = useQuery({ ...workspaceOptions, enabled: connectionId !== undefined });
	useQueryReadRefusal(workspaceOptions.queryKey, workspace.isError, workspace.error);
	const settings = retainedRead(workspace).data;
	const connect = useMutation({
		...startConnection,
		onSuccess: (result) => {
			if (result.nextAction?.type === "REDIRECT") {
				window.location.assign(result.nextAction.url);
			} else {
				toast.error("Figma didn’t return a sign-in page.");
			}
		},
		onError: (error) => {
			if (!stepUpChallengeOf(error)) {
				toast.error("Couldn’t connect Figma", { description: problemDetailOf(error) });
			}
		},
	});
	const disconnect = useMutation({
		...endConnection,
		onSuccess: async () => {
			await client.invalidateQueries({ queryKey: options.queryKey });
			toast.success("Figma disconnected");
		},
		onError: (error) => {
			if (!stepUpChallengeOf(error)) {
				toast.error("Couldn’t disconnect Figma", { description: problemDetailOf(error) });
			}
		},
	});
	const startSignIn = () => connect.mutate({ path: { workspaceSlug }, body: { kind: "FIGMA" } });

	function access(row: IntegrationCatalogEntry): WorkspaceFigmaAccessProps | undefined {
		if (row.noActionReason === "NOT_ENABLED") {
			return { state: "not-enabled" };
		}
		if (row.connectionState === "ACTIVE") {
			// The notice of the level says that the app is unavailable, and nothing here can repair it.
			return row.noActionReason === "APP_UNAVAILABLE"
				? undefined
				: {
						state: "connected",
						onReconnect: startSignIn,
						reconnectPending: connect.isPending,
						disconnectPending: disconnect.isPending,
					};
		}
		if (row.noActionReason === "ERASING") {
			return { state: "erasing" };
		}
		if (row.nextAction === "CONNECT" || row.nextAction === "RECONNECT") {
			return { state: "disconnected", onConnect: startSignIn, pending: connect.isPending };
		}
		return { state: "no-action" };
	}

	if (query.isSuccess && !entry) {
		return (
			<MissingConnection workspaceSlug={workspaceSlug} connectionId={requested} header={header} />
		);
	}
	const target = entry && active && !notEnabled ? disconnectTargetOf(entry) : undefined;
	return (
		<>
			<WorkspaceFigmaConnection
				level={header}
				tool={toolSource(kind)}
				account={entry?.connectionId !== undefined && connectionName(entry.reference)}
				state={catalog.state}
				// While the instance has Figma turned off, the account section says so, and no repair can start.
				notice={
					entry?.connectionId === undefined || notEnabled
						? undefined
						: { problem: entry.problem, entry }
				}
				access={entry && access(entry)}
				files={connectionId === undefined ? undefined : files.props}
				reviews={
					connectionId !== undefined &&
					settings && (
						<ReviewSetup
							workspaceSlug={workspaceSlug}
							connectionId={connectionId}
							source="Figma"
							reviewsEnabled={settings.practicesEnabled}
							reading={reviewReading(files.props.state, files.props.selections.length, syncStopped)}
						/>
					)
				}
				pause={pauseSetup(workspaceSlug, entry, toolSource(kind).name)}
				disconnect={
					target && {
						target,
						disconnectEffects: entry?.disconnectEffects,
						onDisconnect: (selected) =>
							disconnect.mutate({
								path: { workspaceSlug, id: selected.connectionId },
								headers: { "If-Match": selected.etag },
							}),
						pending: disconnect.isPending,
						disabled: connect.isPending,
					}
				}
				cleanup={
					entry?.connectionId !== undefined && (
						<WorkspaceProviderResourceCleanups
							key={`${workspaceSlug}/${entry.connectionId}`}
							workspaceSlug={workspaceSlug}
							connectionId={entry.connectionId}
						/>
					)
				}
			/>
			{credentialConfirmation(connect, FIGMA_HEADING_ID) ??
				credentialConfirmation(disconnect, FIGMA_HEADING_ID) ??
				credentialConfirmation(files.confirmation, FIGMA_INCLUDE_ID, files.confirmation.draft)}
		</>
	);
}
