import { useMutation } from "@tanstack/react-query";
import { useRouter } from "@tanstack/react-router";

import {
	setLearningHelpedByMutation,
	setLearningHelpsWithMutation,
} from "@/api/@tanstack/react-query.gen";
import { deleteLearningEntry, setLearningEntryState } from "@/api/sdk.gen";
import type { LearningRef, ManagedLearningEntry } from "@/api/types.gen";
import {
	filedUnder,
	pathString,
	usePendingMutationIds,
} from "@/lib/hooks/use-pending-mutation-ids";
import { isProblemType, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { typeName } from "./entry-words";
import type { LinkSide, ListChange } from "./EntryLinksDialog";
import { useLearningRefresh } from "./use-managed-entries";

/** Names the writes of one entry, so that its row waits while one runs. Each has the key of the entry in its path. */
export const entryWriteKey = (workspaceSlug: string) => ["learning-entry", workspaceSlug] as const;

interface StateChange {
	path: { workspaceSlug: string; key: string };
	name: string;
	state: "ACTIVE" | "ARCHIVED";
}

/** What an admin does with a whole entry, from a list and from its own page. */
export function useEntryActions(
	workspaceSlug: string,
	{ onDeleted }: { onDeleted?: () => Promise<void> } = {},
) {
	const router = useRouter();
	const { refresh, reportRefusal } = useLearningRefresh(workspaceSlug);
	const mutationKey = entryWriteKey(workspaceSlug);

	const changeState = useMutation({
		mutationKey,
		mutationFn: async ({ path, state }: StateChange) =>
			setLearningEntryState({ path, body: { state }, throwOnError: true }),
		onSuccess: async (_, { path, name, state }) => {
			await refresh();
			toast.success(state === "ARCHIVED" ? `“${name}” archived` : `“${name}” restored`, {
				description:
					state === "ARCHIVED"
						? "Members no longer see it on Learning."
						: "Members see it on Learning again.",
				action: {
					label: "Undo",
					onAction: () =>
						changeState.mutate({
							path,
							name,
							state: state === "ARCHIVED" ? "ACTIVE" : "ARCHIVED",
						}),
				},
			});
		},
		onError: async (error, { name, state }) =>
			reportRefusal(
				state === "ARCHIVED" ? `We could not archive “${name}”` : `We could not restore “${name}”`,
			)(error),
	});

	const saved = {
		onSuccess: refresh,
		onError: reportRefusal("We could not save the links"),
	};
	const helpsWith = useMutation({
		...filedUnder(mutationKey, setLearningHelpsWithMutation()),
		...saved,
	});
	const helpedBy = useMutation({
		...filedUnder(mutationKey, setLearningHelpedByMutation()),
		...saved,
	});

	const remove = useMutation({
		mutationKey,
		mutationFn: async ({
			path,
			expectedRevision,
		}: {
			path: { workspaceSlug: string; key: string };
			expectedRevision: number;
			entry: ManagedLearningEntry;
			/** The page on which the admin said yes. */
			askedOn: string;
		}) => {
			try {
				await deleteLearningEntry({
					path,
					query: { expectedRevision },
					throwOnError: true,
				});
			} catch (error) {
				// Another admin was first, or the answer to an earlier press was lost.
				if (problemStatusOf(error) !== 404) {
					throw error;
				}
			}
		},
		onSuccess: async (_, { entry, askedOn }) => {
			// Away from the page of the entry first: with the next read it has none. An admin who went
			// elsewhere before the answer stays there.
			if (router.latestLocation.pathname === askedOn) {
				await onDeleted?.();
			}
			await refresh();
			toast.success(`${typeName(entry.type)} deleted`);
		},
		onError: async (error, { entry }) => {
			const title = `We could not delete “${entry.name}”`;
			if (isProblemType(error, "learning-entry-in-use")) {
				await refresh();
				toast.error(title, {
					description: "Another admin published it in the meantime. You can archive it instead.",
				});
			} else {
				await reportRefusal(title)(error);
			}
		},
	});

	return {
		pendingKeys: usePendingMutationIds(mutationKey, (variables) => pathString(variables, "key")),
		isChangingState: changeState.isPending,
		isDeleting: remove.isPending,
		isLinking: helpsWith.isPending || helpedBy.isPending,
		onSetState: (entry: Pick<LearningRef, "key" | "name">, state: StateChange["state"]) =>
			changeState.mutate({ path: { workspaceSlug, key: entry.key }, name: entry.name, state }),
		/** Answers whether the change is saved. */
		onSetLinks: async (
			{ key }: Pick<LearningRef, "key">,
			side: LinkSide,
			change: ListChange,
		): Promise<boolean> => {
			const write = { path: { workspaceSlug, key }, body: change };
			return (side === "helpsWith" ? helpsWith.mutateAsync(write) : helpedBy.mutateAsync(write))
				.then(() => true)
				.catch(() => false);
		},
		/** Only an entry that nobody published can go, and it always has a draft. */
		onDelete: (entry: ManagedLearningEntry) => {
			if (entry.draft !== null) {
				remove.mutate({
					path: { workspaceSlug, key: entry.key },
					expectedRevision: entry.draft.revision,
					entry,
					askedOn: router.latestLocation.pathname,
				});
			}
		},
	};
}
