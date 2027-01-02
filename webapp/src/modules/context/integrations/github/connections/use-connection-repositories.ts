import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { type ComponentProps, useState } from "react";

import {
	endConnectionRepositoryMutation,
	getConnectionRepositoryOptions,
	includeConnectionRepositoriesMutation,
	listAvailableConnectionRepositoriesOptions,
	listConnectionRepositoriesOptions,
	listConnectionRepositoriesQueryKey,
	updateConnectionRepositoryMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	ConnectionRepository,
	IntegrationCatalogEntry,
	ListConnectionRepositoriesData,
} from "@/api/types.gen";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { startConnection } from "@/modules/context/connections/connection-changes-cache";
import { removalState } from "@/modules/context/connections/removed-work";
import { useWorkspaceTools } from "@/modules/context/connections/workspace-tools";
import type { WorkspaceGitHubReconnect } from "@/modules/context/integrations/github/connections/WorkspaceGitHubReconnect";
import { syncPollInterval } from "@/modules/context/sync/sync-poll";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const connectionRepositoriesKey = (path: ListConnectionRepositoriesData["path"]) =>
	listConnectionRepositoriesQueryKey({ path });

interface Target {
	kind: string | undefined;
	workspaceSlug: string;
	connectionId: number | undefined;
	/** The server refuses each read and step while the connection is not active. */
	active: boolean;
	/** A sync that runs changes the states, so the list reads quickly until it ends. */
	syncing: boolean;
	/** A step changes what the sync status, the history and the setup summary show. */
	onChanged: () => void;
}

/** Several connections can read one repository. Only one of them writes the reviews. */
function readerNote({ acting, alsoReadBy, reason }: ConnectionRepository) {
	if (
		reason !== undefined ||
		acting !== false ||
		alsoReadBy === undefined ||
		alsoReadBy.length === 0
	) {
		return reason;
	}
	return "Another connection reviews the work in this repository.";
}

/**
 * The repositories that a GitHub connection includes, the steps the server allows on each, and the
 * addition of one by its full name. The removal dialog reads what the removal erases when it opens.
 */
export function useConnectionRepositories({
	workspaceSlug,
	connectionId,
	kind,
	active,
	syncing,
	onChanged,
}: Target) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug, connectionId: connectionId ?? -1 };
	const enabled = kind === "GITHUB" && active && connectionId !== undefined;

	const listOptions = listConnectionRepositoriesOptions({ path });
	const list = useQuery({
		...listOptions,
		enabled,
		// A new repository is imported before the sync status knows it.
		refetchInterval: ({ state }) =>
			syncPollInterval(
				syncing ||
					(state.data?.repositories.some((repository) => repository.state === "importing") ??
						false),
			),
	});
	useQueryReadRefusal(listOptions.queryKey, list.isError, list.error);
	const repositories = retainedRead(list);
	const refresh = () => {
		void queryClient.invalidateQueries({ queryKey: listOptions.queryKey });
		onChanged();
	};

	const [pendingId, setPendingId] = useState<string>();
	const act = useMutation({
		...updateConnectionRepositoryMutation(),
		onSuccess: ({ name }) => {
			toast.success(`This connection now reviews the work in ${name}`);
		},
		onError: (error) => {
			toast.error("Couldn’t change which connection reviews the work", {
				description: problemDetailOf(error),
			});
		},
		onSettled: () => {
			setPendingId(undefined);
			refresh();
		},
	});

	// The dialog belongs to a repository on the list. When the repository leaves the list, also
	// because the read is refused or the connection stops, the dialog closes and does not open again by itself.
	const listed = repositories.data?.repositories ?? [];
	const [endingId, setEndingId] = useState<string>();
	if (
		endingId !== undefined &&
		!(
			enabled &&
			listed.some(({ nativeId, can }) => nativeId === endingId && can?.includes("end") === true)
		)
	) {
		setEndingId(undefined);
	}
	const detailOptions = getConnectionRepositoryOptions({
		path: { ...path, nativeId: endingId ?? "" },
	});
	const detail = useQuery({
		...detailOptions,
		enabled: enabled && endingId !== undefined,
		// The version must be the current one, and what a removal erases depends on the other connections.
		staleTime: 0,
		gcTime: 0,
	});
	const end = useMutation({
		...endConnectionRepositoryMutation(),
		onSuccess: (_, { path: removed }) => {
			toast.success("Repository removed");
			// A dialog that opened for another repository in the meantime stays.
			setEndingId((current) => (current === removed.nativeId ? undefined : current));
		},
		onError: (error) => {
			// The repository changed after the dialog read it. The dialog stays and reads it again.
			if (problemStatusOf(error) === 409) {
				toast.error("This repository changed. Review the updated list before removing it.");
				void queryClient.invalidateQueries({ queryKey: detailOptions.queryKey });
				return;
			}
			toast.error("Couldn’t remove the repository", { description: problemDetailOf(error) });
		},
		onSettled: () => {
			setPendingId(undefined);
			refresh();
		},
	});
	const version = detail.data?.repository.version;
	const workspaceTools = useWorkspaceTools();

	const include = useMutation({
		...includeConnectionRepositoriesMutation(),
		onSettled: refresh,
	});

	return {
		enabled,
		chosenInGitHub: repositories.data?.chosenInGitHub ?? false,
		entries: listed.map((repository) => ({
			nativeId: repository.nativeId,
			name: repository.name,
			state: repository.state,
			acting: repository.acting,
			reason: readerNote(repository),
			updatedAt: repository.updatedAt,
			historySince: repository.historySince,
			can: repository.can ?? [],
		})),
		state: repositories.state,
		pendingId,
		onAct: ({ nativeId }: { nativeId: string }) => {
			setPendingId(nativeId);
			act.mutate({ path: { ...path, nativeId }, body: { acting: true } });
		},
		endingId,
		ending: removalState(detail, workspaceTools),
		onEndingChange: (repository: { nativeId: string } | undefined) => {
			setEndingId(repository?.nativeId);
		},
		onEnd: ({ nativeId }: { nativeId: string }) => {
			if (version === undefined) {
				return;
			}
			setPendingId(nativeId);
			end.mutate({ path: { ...path, nativeId }, query: { version } });
		},
		/** Resolves with why the repository was not added, or nothing when it was. */
		onAdd: async (fullName: string): Promise<string | undefined> => {
			try {
				const {
					repositories: [found],
				} = await queryClient.query({
					...listAvailableConnectionRepositoriesOptions({ path, query: { q: fullName } }),
					staleTime: 0,
					gcTime: 0,
					retry: false,
				});
				if (!found) {
					return "Either GitHub shows no repository with this name to this connection, or it is added already.";
				}
				const { results } = await include.mutateAsync({
					path,
					body: { repositories: [{ nativeId: found.nativeId, name: found.name }] },
				});
				return results[0]?.refusal;
			} catch (error) {
				return problemDetailOf(error);
			}
		},
	};
}

/** The way back to a disconnected app installation. A token connection returns through the token form. */
export function useGitHubReconnect(
	workspaceSlug: string,
	entry: IntegrationCatalogEntry | undefined,
): ComponentProps<typeof WorkspaceGitHubReconnect> | undefined {
	const install = useMutation({
		...startConnection,
		onSuccess: (result) => {
			if (result.nextAction?.type !== "REDIRECT") {
				throw new Error("The answer to connecting GitHub has no page to open.");
			}
			window.location.assign(result.nextAction.url);
		},
		onError: (e) => {
			toast.error("Couldn’t reconnect GitHub", { description: problemDetailOf(e) });
		},
	});
	if (
		entry?.kind !== "GITHUB" ||
		!entry.managedAtProvider ||
		entry.connectionState !== "DISCONNECTED" ||
		entry.noActionReason === "ERASING"
	) {
		return undefined;
	}
	return {
		reference: entry.reference,
		onReconnect:
			entry.nextAction === "RECONNECT"
				? () => install.mutate({ path: { workspaceSlug }, body: { kind: "GITHUB" } })
				: undefined,
		pending: install.isPending,
	};
}
