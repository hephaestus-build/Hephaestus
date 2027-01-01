import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, useState } from "react";
import {
	createConnectionMutation,
	getConnectionReviewsOptions,
	getWorkspaceQueryKey,
	getWorkspaceSetupQueryKey,
	listWorkspacesQueryKey,
	setConnectionReviewsMutation,
	disconnectConnectionMutation,
	getIntegrationCatalogOptions,
	listFigmaSelectionsOptions,
	removeFigmaSelectionMutation,
	selectFigmaFilesMutation,
} from "@/api/@tanstack/react-query.gen";
import { checkFigmaSelection } from "@/api/sdk.gen";
import { DisconnectDialog } from "@/areas/connections/admin/integrations/DisconnectDialog";
import { WorkspaceConnectionEntries } from "@/areas/connections/admin/integrations/WorkspaceConnectionEntries";
import { WorkspaceConnectionStateNotice } from "@/areas/connections/admin/integrations/WorkspaceConnectionStateNotice";
import {
	disconnectTargetOf,
	type DisconnectTarget,
} from "@/areas/connections/lib/disconnect-target";
import { liveConnectionId, selectedConnection } from "@/areas/connections/lib/live-connection";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { DrawerBody } from "@/components/ui/drawer";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { FileSelection, type SelectionCheck } from "@/integrations/figma/components/FileSelection";
import { readRetry } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { credentialConfirmation } from "@/routes/_authenticated/-credential-confirmation";
import { WorkspaceProviderResourceCleanups } from "@/routes/_authenticated/-provider-resource-cleanup";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { MissingConnection } from "./-MissingConnection";
import type { ConnectionLevelProps } from "./-RepositoryConnection";

function ReviewPermission({
	workspaceSlug,
	connectionId,
}: {
	workspaceSlug: string;
	connectionId: number;
}) {
	const id = useId();
	const client = useQueryClient();
	const path = { workspaceSlug, id: connectionId };
	const options = getConnectionReviewsOptions({ path });
	const permission = useQuery({ ...options, refetchOnMount: "always" });
	useQueryReadRefusal(options.queryKey, permission.isError, permission.error);
	const change = useMutation({
		...setConnectionReviewsMutation(),
		onError: (error) => {
			if (!stepUpChallengeOf(error)) {
				toast.error("Couldn’t save the permission to comment", {
					description: problemDetailOf(error),
				});
			}
		},
		onSettled: async () => {
			await Promise.all(
				[
					options.queryKey,
					getWorkspaceQueryKey({ path: { workspaceSlug } }),
					getWorkspaceSetupQueryKey({ path: { workspaceSlug } }),
					listWorkspacesQueryKey(),
				].map(async (queryKey) => client.invalidateQueries({ queryKey })),
			);
		},
	});
	if (permission.isError) {
		return (
			<QueryErrorAlert
				title="Couldn’t check the permission to comment"
				error={permission.error}
				{...readRetry(permission)}
			/>
		);
	}
	if (!permission.data || !permission.isFetchedAfterMount) {
		return (
			<LoadingRegion label="Checking permission to comment…">
				<Skeleton className="h-14 w-full" />
			</LoadingRegion>
		);
	}
	const { enabled } = permission.data;
	return (
		<div className="grid justify-items-start gap-2" tabIndex={-1} id={id}>
			<h3 className="text-sm font-medium">Reviews in Figma</h3>
			<p className="text-sm">
				{enabled
					? "Hephaestus can comment, reply and react on files shared with the workspace. It posts corrections as replies."
					: "Hephaestus cannot post comments, replies or reactions in Figma."}
			</p>
			<p className="text-sm text-muted-foreground">
				Changing this permission turns on Reviews for the workspace.
			</p>
			<Button
				size="sm"
				variant="outline"
				pending={change.isPending}
				onClick={() => change.mutate({ path, body: { enabled: !enabled } })}
			>
				{enabled ? "Stop comments in Figma" : "Allow comments in Figma"}
			</Button>
			{credentialConfirmation(change, id)}
		</div>
	);
}

function Selections({
	workspaceSlug,
	connectionId,
}: {
	workspaceSlug: string;
	connectionId: number;
}) {
	const path = { workspaceSlug, connectionId };
	const id = useId();
	const options = listFigmaSelectionsOptions({ path });
	const selections = useQuery({ ...options, gcTime: 0 });
	useQueryReadRefusal(options.queryKey, selections.isError, selections.error);
	const { state, data } = retainedRead(selections);
	const [ending, setEnding] = useState<string>();
	const [adding, setAdding] = useState(false);
	const check = useMutation({
		mutationFn: async (scope: string) => {
			const { data: result } = await checkFigmaSelection({
				path,
				query: { scope },
				throwOnError: true,
			});
			return { scope, ...result };
		},
	});
	const include = useMutation({
		...selectFigmaFilesMutation(),
		onSuccess: async () => {
			setAdding(false);
			check.reset();
			await selections.refetch();
		},
	});
	const remove = useMutation({
		...removeFigmaSelectionMutation(),
		onSuccess: async () => {
			setEnding(undefined);
			await selections.refetch();
		},
		onError: (error) =>
			toast.error("Couldn’t remove the selection", { description: problemDetailOf(error) }),
	});
	function checked(): SelectionCheck {
		if (check.isPending) {
			return { status: "checking" };
		}
		if (check.isError) {
			return {
				status: "error",
				message: problemDetailOf(check.error),
			};
		}
		if (!check.data) {
			return { status: "idle" };
		}
		return {
			status: "checked",
			...check.data,
			files: check.data.files ?? 0,
			saving: include.isPending,
			error: include.isError ? problemDetailOf(include.error) : undefined,
		};
	}
	function reset() {
		check.reset();
		include.reset();
	}
	return (
		<>
			<ReviewPermission workspaceSlug={workspaceSlug} connectionId={connectionId} />
			<WorkspaceConnectionEntries
				noun={{ one: "selection", many: "selections" }}
				tool="Figma"
				state={state}
				entries={(data ?? []).map((selection) => ({
					nativeId: selection.id,
					name: selection.scope.replace("file:", "File ").replace("folder:", "Folder "),
					note: {
						text:
							selection.workspaceVisible === true
								? "Everyone in this workspace"
								: "Only members with confirmed Figma access",
					},
					can: ["end"],
				}))}
				add={
					<Button
						id={id}
						size="sm"
						disabled={include.isPending}
						onClick={() => {
							reset();
							setAdding(!adding);
						}}
					>
						{adding ? "Cancel" : "Include files"}
					</Button>
				}
				pendingId={remove.isPending ? remove.variables.path.selection : undefined}
				ending={
					ending === undefined
						? undefined
						: {
								nativeId: ending,
								state: {
									status: "ready",
									removes: ["the selected files from Work"],
									keeps: ["The originals and comments stay in Figma."],
									undo: "You can include the files again.",
								},
							}
				}
				onEndingChange={(entry) => setEnding(entry?.nativeId)}
				onEnd={(entry) => remove.mutate({ path: { ...path, selection: entry.nativeId } })}
			/>
			{adding && (
				<FileSelection
					check={checked()}
					onCheck={(scope) => check.mutate(scope)}
					onChange={reset}
					onInclude={(scope, workspaceVisible) =>
						include.mutate({ path, body: { scope, workspaceVisible } })
					}
				/>
			)}
			{credentialConfirmation(include, id)}
		</>
	);
}

export function FigmaConnection({
	workspaceSlug,
	connectionId: requested,
	header,
	name,
}: ConnectionLevelProps) {
	const client = useQueryClient();
	const id = useId();
	const options = getIntegrationCatalogOptions({ path: { workspaceSlug } });
	const query = useQuery(options);
	useQueryReadRefusal(options.queryKey, query.isError, query.error);
	const entry = selectedConnection(query.data, requested, (row) => row.kind === "FIGMA");
	const connectionId = liveConnectionId(entry);
	const target = entry && disconnectTargetOf(entry);
	const [confirming, setConfirming] = useState<DisconnectTarget | null>(null);
	const connect = useMutation({
		...createConnectionMutation(),
		onSuccess: (result) => {
			if (result.nextAction?.type === "REDIRECT") {
				window.location.assign(result.nextAction.url);
			} else {
				toast.error("Figma didn’t return a sign-in page.");
			}
		},
		onError: (error) =>
			toast.error("Couldn’t connect Figma", { description: problemDetailOf(error) }),
	});
	const disconnect = useMutation({
		...disconnectConnectionMutation(),
		onSuccess: async () => {
			await client.invalidateQueries({ queryKey: options.queryKey });
			toast.success("Figma disconnected");
		},
		onError: (error) =>
			toast.error("Couldn’t disconnect Figma", { description: problemDetailOf(error) }),
	});
	if (query.isSuccess && !entry) {
		return (
			<MissingConnection workspaceSlug={workspaceSlug} connectionId={requested} header={header} />
		);
	}
	const active = entry?.connectionState === "ACTIVE";
	return (
		<>
			<LevelHeader {...header} current={name} />
			<DrawerBody className="space-y-6">
				{query.isPending && <Skeleton className="h-48 w-full" />}
				{query.isError && (
					<QueryErrorAlert
						title="Couldn’t load the Figma connection"
						error={query.error}
						{...readRetry(query)}
					/>
				)}
				{query.isSuccess && entry && (
					<>
						<WorkspaceConnectionStateNotice
							entry={entry}
							problem={entry.problem}
							notEnabled={entry.noActionReason === "NOT_ENABLED"}
						/>
						{active && entry.noActionReason !== "APP_UNAVAILABLE" && connectionId !== undefined && (
							<Selections
								key={connectionId}
								workspaceSlug={workspaceSlug}
								connectionId={connectionId}
							/>
						)}
						{!active && (
							<p>
								Connect an account that can open the designs. You choose the files and who can see
								them after you sign in.
							</p>
						)}
						<div className="flex flex-wrap gap-2">
							<Button
								id={id}
								variant={active ? "outline" : "default"}
								pending={connect.isPending}
								disabled={
									entry.noActionReason === "NOT_ENABLED" ||
									entry.noActionReason === "APP_UNAVAILABLE" ||
									disconnect.isPending
								}
								onClick={() => connect.mutate({ path: { workspaceSlug }, body: { kind: "FIGMA" } })}
							>
								{active ? "Reconnect Figma" : "Connect Figma"}
							</Button>
							{active && target && (
								<Button
									variant="destructive-outline"
									disabled={connect.isPending}
									pending={disconnect.isPending}
									onClick={() => setConfirming(target)}
								>
									Disconnect Figma…
								</Button>
							)}
						</div>
						<DisconnectDialog
							tool="FIGMA"
							target={confirming}
							effects={entry.disconnectEffects}
							onClose={() => setConfirming(null)}
							onConfirm={(selected) =>
								disconnect.mutate({
									path: { workspaceSlug, id: selected.connectionId },
									headers: { "If-Match": selected.etag },
								})
							}
						/>
						{credentialConfirmation(connect, id)}
						{credentialConfirmation(disconnect, id)}
						{entry.connectionId !== undefined && (
							<WorkspaceProviderResourceCleanups
								workspaceSlug={workspaceSlug}
								connectionId={entry.connectionId}
							/>
						)}
					</>
				)}
			</DrawerBody>
		</>
	);
}
