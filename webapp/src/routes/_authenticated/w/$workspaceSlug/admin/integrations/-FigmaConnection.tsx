import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	checkFigmaSelectionOptions,
	createConnectionMutation,
	disconnectConnectionMutation,
	getIntegrationCatalogOptions,
	getWorkspaceOptions,
	listFigmaSelectionsOptions,
	removeFigmaSelectionMutation,
	selectFigmaFilesMutation,
} from "@/api/@tanstack/react-query.gen";
import type { IntegrationCatalogEntry, SelectFigmaFiles } from "@/api/types.gen";
import { connectionName } from "@/areas/context/connections/admin/integrations/connection-name";
import type { IncludeFilesDialogProps } from "@/areas/context/connections/admin/integrations/figma/IncludeFilesDialog";
import {
	FIGMA_HEADING_ID,
	type WorkspaceFigmaAccessProps,
} from "@/areas/context/connections/admin/integrations/WorkspaceFigmaAccess";
import {
	FIGMA_INCLUDE_ID,
	WorkspaceFigmaConnection,
} from "@/areas/context/connections/admin/integrations/WorkspaceFigmaConnection";
import { disconnectTargetOf } from "@/areas/context/connections/lib/disconnect-target";
import { selectedConnection } from "@/areas/context/connections/lib/live-connection";
import { toolSource } from "@/domain/integrations/tools";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import {
	credentialConfirmation,
	useCredentialDraft,
} from "@/routes/_authenticated/-credential-confirmation";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import {
	retainedRead,
	retainedReadFailure,
	type RetainedReadState,
} from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { MissingConnection } from "./-MissingConnection";
import type { ConnectionLevelProps } from "./-RepositoryConnection";
import { ReviewSetup } from "./-ReviewSetup";

/**
 * The files and folders of one connection, with the step that includes one more. `interrupted` is
 * the choice that a confirmation of the sign-in stopped, and the step starts from it again.
 */
function useFigmaFiles(
	workspaceSlug: string,
	connectionId: number | undefined,
	interrupted: SelectFigmaFiles | undefined,
) {
	const path = { workspaceSlug, connectionId: connectionId ?? 0 };
	const options = listFigmaSelectionsOptions({ path });
	const selections = useQuery({ ...options, gcTime: 0, enabled: connectionId !== undefined });
	useQueryReadRefusal(options.queryKey, selections.isError, selections.error);
	const { state, data } = retainedRead(selections);
	const [endingId, setEndingId] = useState<string>();
	const [initial, setInitial] = useState(interrupted);
	const [includeOpen, setIncludeOpen] = useState(interrupted !== undefined);
	const [checkedScope, setCheckedScope] = useState(interrupted?.scope);
	const check = useQuery({
		...checkFigmaSelectionOptions({ path, query: { scope: checkedScope ?? "" } }),
		gcTime: 0,
		// The admin asked and waits for the answer. Only a new press asks again.
		retry: false,
		staleTime: Infinity,
		enabled: connectionId !== undefined && checkedScope !== undefined,
	});
	const include = useMutation({
		...selectFigmaFilesMutation(),
		onSuccess: async () => {
			setIncludeOpen(false);
			setCheckedScope(undefined);
			await selections.refetch();
		},
		// The confirmation of the sign-in takes the place of the choice, and gives it back.
		onError: (error, { body }) => {
			if (stepUpChallengeOf(error)) {
				setInitial(body);
				setIncludeOpen(false);
			}
		},
	});
	const remove = useMutation({
		...removeFigmaSelectionMutation(),
		onSuccess: async () => {
			setEndingId(undefined);
			await selections.refetch();
		},
		onError: (error) =>
			toast.error("Couldn’t remove the selection", { description: problemDetailOf(error) }),
	});
	function checked(): IncludeFilesDialogProps["check"] {
		if (check.isFetching) {
			return { status: "checking" };
		}
		if (check.isError) {
			return { status: "error", message: problemDetailOf(check.error) };
		}
		if (checkedScope === undefined || !check.data) {
			return { status: "idle" };
		}
		return {
			status: "checked",
			scope: checkedScope,
			...check.data,
			files: check.data.files ?? 0,
			saving: include.isPending,
			error:
				include.isError && !stepUpChallengeOf(include.error)
					? problemDetailOf(include.error)
					: undefined,
		};
	}
	function reset() {
		setCheckedScope(undefined);
		include.reset();
	}
	return {
		confirmation: {
			error: include.error,
			reset: () => {
				include.reset();
				setIncludeOpen(true);
			},
			draft: include.variables?.body,
		},
		props: {
			state,
			selections: data ?? [],
			removingId: remove.isPending ? remove.variables.path.selection : undefined,
			endingId,
			onEndingChange: (selection: { id: string } | undefined) => setEndingId(selection?.id),
			onEnd: (selection: { id: string }) =>
				remove.mutate({ path: { ...path, selection: selection.id } }),
			includeOpen,
			onIncludeOpenChange: (open: boolean) => {
				reset();
				setInitial(undefined);
				setIncludeOpen(open);
			},
			initial,
			check: checked(),
			onCheck: (scope: string) => {
				if (scope === checkedScope) {
					void check.refetch();
				} else {
					setCheckedScope(scope);
				}
			},
			onChange: reset,
			onInclude: (scope: string, workspaceVisible: boolean) =>
				include.mutate({ path, body: { scope, workspaceVisible } }),
		},
	};
}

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
	const options = getIntegrationCatalogOptions({ path: { workspaceSlug } });
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const catalog = retainedRead(query);
	const entry = selectedConnection(catalog.data, requested, (row) => row.kind === "FIGMA");
	const active = entry?.connectionState === "ACTIVE";
	const notEnabled = entry?.noActionReason === "NOT_ENABLED";
	// The server refuses each action on a connection whose app or integration is turned off.
	const usable = active && !notEnabled && entry.noActionReason !== "APP_UNAVAILABLE";
	const connectionId = usable ? entry.connectionId : undefined;
	// The server stops the sync of a connection with such a problem, and offers no action on it.
	const syncStopped = entry?.noActionReason === "PROBLEM";
	const files = useFigmaFiles(
		workspaceSlug,
		connectionId,
		stored && "scope" in stored ? stored : undefined,
	);
	const workspaceOptions = getWorkspaceOptions({ path: { workspaceSlug } });
	const workspace = useQuery({ ...workspaceOptions, enabled: connectionId !== undefined });
	useQueryReadRefusal(workspaceOptions.queryKey, workspace.isError, workspace.error);
	const settings = retainedRead(workspace).data;
	const connect = useMutation({
		...createConnectionMutation(),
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
		...disconnectConnectionMutation(),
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
