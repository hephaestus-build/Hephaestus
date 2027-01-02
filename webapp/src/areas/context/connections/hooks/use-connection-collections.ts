import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	endConnectionCollectionMutation,
	getConnectionCollectionOptions,
	includeConnectionCollectionsMutation,
	listAvailableConnectionCollectionsOptions,
	listConnectionCollectionsOptions,
	listConnectionCollectionsQueryKey,
	updateConnectionCollectionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ListConnectionCollectionsData } from "@/api/types.gen";
import { removalState } from "@/areas/context/connections/lib/removed-work";
import { syncPollInterval } from "@/areas/context/connections/lib/sync-poll";
import { useWorkspaceTools } from "@/domain/workspaces/workspace-tools";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const connectionCollectionsKey = (path: ListConnectionCollectionsData["path"]) =>
	listConnectionCollectionsQueryKey({ path });

interface Target {
	workspaceSlug: string;
	connectionId: number | undefined;
	/** The server refuses each read and step while the connection is not active. */
	active: boolean;
	/** A sync that runs changes the states, so the list reads quickly until it ends. */
	syncing: boolean;
	/** A step changes what the sync status and the history show. */
	onChanged: () => void;
}

/**
 * The collections that a connection includes, the steps the server allows on each, and the
 * collections it can include. The removal dialog reads what the removal erases when it opens.
 */
export function useConnectionCollections({
	workspaceSlug,
	connectionId,
	active,
	syncing,
	onChanged,
}: Target) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug, connectionId: connectionId ?? -1 };
	const enabled = active && connectionId !== undefined;

	const listOptions = listConnectionCollectionsOptions({ path });
	const list = useQuery({
		...listOptions,
		enabled,
		// A new collection is imported before the sync status knows it.
		refetchInterval: ({ state }) =>
			syncPollInterval(
				syncing ||
					(state.data?.collections.some((collection) => collection.state === "importing") ?? false),
			),
	});
	useQueryReadRefusal(listOptions.queryKey, list.isError, list.error);
	const collections = retainedRead(list);
	const refresh = () => {
		void queryClient.invalidateQueries({ queryKey: listOptions.queryKey });
		onChanged();
	};

	const [pendingId, setPendingId] = useState<string>();
	const update = useMutation({
		...updateConnectionCollectionMutation(),
		onSuccess: ({ state }) => {
			toast.success(state === "paused" ? "Collection paused" : "Collection resumed");
		},
		onError: (error, { body }) => {
			toast.error(`Couldn’t ${body.paused ? "pause" : "resume"} the collection`, {
				description: problemDetailOf(error),
			});
		},
		onSettled: () => {
			setPendingId(undefined);
			refresh();
		},
	});
	const setPaused = ({ nativeId }: { nativeId: string }, paused: boolean) => {
		setPendingId(nativeId);
		update.mutate({ path: { ...path, nativeId }, body: { paused } });
	};

	// The dialog belongs to a collection on the list. When the collection leaves the list, also
	// because the read is refused or the connection stops, the dialog closes and does not open again by itself.
	const listed = collections.data?.collections ?? [];
	const [endingId, setEndingId] = useState<string>();
	if (
		endingId !== undefined &&
		!(enabled && listed.some(({ nativeId }) => nativeId === endingId))
	) {
		setEndingId(undefined);
	}
	const detailOptions = getConnectionCollectionOptions({
		path: { ...path, nativeId: endingId ?? "" },
	});
	const detail = useQuery({
		...detailOptions,
		enabled: enabled && endingId !== undefined,
		// The version must be the current one, and what a removal erases can change with a sync.
		staleTime: 0,
		gcTime: 0,
	});
	const end = useMutation({
		...endConnectionCollectionMutation(),
		onSuccess: (_, { path: removed }) => {
			toast.success("Collection removed");
			// A dialog that opened for another collection in the meantime stays.
			setEndingId((current) => (current === removed.nativeId ? undefined : current));
		},
		onError: (error) => {
			// The collection changed after the dialog read it. The dialog stays and reads it again.
			if (problemStatusOf(error) === 409) {
				toast.error("This collection changed. Review the updated list before removing it.");
				void queryClient.invalidateQueries({ queryKey: detailOptions.queryKey });
				return;
			}
			toast.error("Couldn’t remove the collection", { description: problemDetailOf(error) });
		},
		onSettled: () => {
			setPendingId(undefined);
			refresh();
		},
	});
	const version = detail.data?.collection.version;
	const workspaceTools = useWorkspaceTools();

	const [addOpen, setAddOpen] = useState(false);
	if (addOpen && !enabled) {
		setAddOpen(false);
	}
	const available = useQuery({
		...listAvailableConnectionCollectionsOptions({ path }),
		enabled: addOpen && enabled,
		// Each open reads again, so a collection shared with the key a moment ago appears.
		staleTime: 0,
		retry: false,
	});
	const include = useMutation({
		...includeConnectionCollectionsMutation(),
		onSettled: refresh,
	});

	return {
		enabled,
		collections: listed,
		state: collections.state,
		pendingId,
		onPause: (collection: { nativeId: string }) => setPaused(collection, true),
		onResume: (collection: { nativeId: string }) => setPaused(collection, false),
		endingId,
		ending: removalState(detail, workspaceTools),
		onEndingChange: (collection: { nativeId: string } | undefined) => {
			setEndingId(collection?.nativeId);
		},
		onEnd: ({ nativeId }: { nativeId: string }) => {
			if (version === undefined) {
				return;
			}
			setPendingId(nativeId);
			end.mutate({ path: { ...path, nativeId }, query: { version } });
		},
		addOpen,
		onAddOpenChange: setAddOpen,
		available: panelState(available, ({ collections: items }) => ({
			status: "ready" as const,
			items,
		})),
		/** Resolves with what the server included and what it refused, each with its reason. */
		onInclude: async (nativeIds: readonly string[]) => {
			const { results } = await include.mutateAsync({
				path,
				body: { collections: nativeIds.map((nativeId) => ({ nativeId })) },
			});
			return results;
		},
	};
}
