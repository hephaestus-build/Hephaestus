import { useMutation, useQueryClient } from "@tanstack/react-query";

import {
	getLearningCatalogEntryQueryKey,
	listLearningCatalogQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { setLearningCatalogOffered } from "@/api/sdk.gen";
import type { LearningCatalogEntry } from "@/api/types.gen";
import { toast } from "@/lib/toast";

import { showLearningRefusal } from "@/modules/learning/entry/use-managed-entries";

/** Names the writes of one entry, so that its row waits while one runs. Each has the key of the entry in its path. */
export const CATALOG_WRITE_KEY = ["learning-catalog-entry"] as const;

const entryKey = (key: string) => getLearningCatalogEntryQueryKey({ path: { key } });

/** Shows what the server answered, and reads the catalog again after a write. */
export function useCatalogRefresh() {
	const queryClient = useQueryClient();
	const listKey = listLearningCatalogQueryKey();
	return {
		refreshList: async () => queryClient.invalidateQueries({ queryKey: listKey }),
		refresh: async (key: string) => {
			await Promise.all([
				queryClient.invalidateQueries({ queryKey: listKey }),
				queryClient.invalidateQueries({ queryKey: entryKey(key) }),
			]);
		},
		showEntry: async (entry: LearningCatalogEntry) => {
			// A read that started before the write would put the old text back.
			await queryClient.cancelQueries({ queryKey: entryKey(entry.key) });
			queryClient.setQueryData(entryKey(entry.key), entry);
		},
		forgetEntry: (key: string) => queryClient.removeQueries({ queryKey: entryKey(key) }),
	};
}

interface OfferChange {
	path: { key: string };
	name: string;
	tag: string;
	offered: boolean;
}

/** Includes an entry for workspaces, or excludes it. Both run at once, and each can be undone. */
export function useCatalogOffer() {
	const { refresh, refreshList, showEntry } = useCatalogRefresh();
	const offer = useMutation({
		mutationKey: CATALOG_WRITE_KEY,
		mutationFn: async ({ path, tag, offered }: OfferChange) => {
			const { data } = await setLearningCatalogOffered({
				path,
				body: { tag, offered },
				throwOnError: true,
			});
			return data;
		},
		onSuccess: async (entry, { path, name, offered }) => {
			await showEntry(entry);
			await refreshList();
			toast.success(offered ? `“${name}” included` : `“${name}” excluded`, {
				description: offered
					? "Workspaces can take it again."
					: "No workspace can take it now. A workspace that has it keeps it.",
				action: {
					label: "Undo",
					onAction: () => offer.mutate({ path, name, tag: entry.tag, offered: !offered }),
				},
			});
		},
		onError: async (error, { path, name, offered }) => {
			await refresh(path.key);
			showLearningRefusal(
				offered ? `We could not include “${name}”` : `We could not exclude “${name}”`,
				error,
			);
		},
	});
	return {
		isOffering: offer.isPending,
		setOffered: (entry: { key: string; name: string; tag: string }, offered: boolean) =>
			offer.mutate({ path: { key: entry.key }, name: entry.name, tag: entry.tag, offered }),
	};
}
