import { useMutation } from "@tanstack/react-query";
import { useState } from "react";

import { setMaterialCompetenciesMutation } from "@/api/@tanstack/react-query.gen";
import { deleteLearningEntry, setLearningEntryState } from "@/api/sdk.gen";
import {
	filedUnder,
	pathString,
	usePendingMutationIds,
} from "@/lib/hooks/use-pending-mutation-ids";
import { isProblemType, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import type { DeleteLearningEntryDialogProps } from "./DeleteLearningEntryDialog";
import type { LearningRef, ManagedEntry } from "./learning-api";
import { learningKindName } from "./learning-words";
import type { ListChange } from "./MaterialCompetenciesDialog";
import { useLearningRefresh } from "./use-managed-entries";

/** Names the writes of one entry, so that its row waits while one runs. Each has the key of the entry in its path. */
export const entryWriteKey = (workspaceSlug: string) => ["learning-entry", workspaceSlug] as const;

interface StateChange {
	path: { workspaceSlug: string; key: string };
	name: string;
	state: "ACTIVE" | "ARCHIVED";
}

function deleteFailure(error: unknown): DeleteLearningEntryDialogProps["failure"] {
	if (error === null) {
		return null;
	}
	if (isProblemType(error, "learning-entry-in-use")) {
		return "IN_USE";
	}
	return isProblemType(error, "changed-since-shown") ? "CHANGED" : { error };
}

/** What an admin does with a whole competency or practice, from the list and from its own page. */
export function useEntryActions(
	workspaceSlug: string,
	{ onDeleted }: { onDeleted?: () => Promise<void> } = {},
) {
	const { refresh, reportRefusal } = useLearningRefresh(workspaceSlug);
	const mutationKey = entryWriteKey(workspaceSlug);
	const [deleting, setDeleting] = useState<ManagedEntry | null>(null);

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
	const setState = (entry: Pick<LearningRef, "key" | "name">, state: StateChange["state"]) =>
		changeState.mutate({ path: { workspaceSlug, key: entry.key }, name: entry.name, state });

	const chooseCompetencies = useMutation({
		...filedUnder(mutationKey, setMaterialCompetenciesMutation()),
		onSuccess: refresh,
		onError: reportRefusal("We could not save the competencies"),
	});

	const remove = useMutation({
		mutationKey,
		mutationFn: async ({
			path,
			entry,
		}: {
			path: { workspaceSlug: string; key: string };
			entry: ManagedEntry;
		}) => {
			try {
				await deleteLearningEntry({
					path,
					query: {
						currentVersion: entry.currentVersion ?? undefined,
						draftRevision: entry.draft?.revision,
					},
					throwOnError: true,
				});
			} catch (error) {
				// Another admin was first, or the answer to an earlier press was lost.
				if (problemStatusOf(error) !== 404) {
					throw error;
				}
			}
		},
		onSuccess: async (_, { entry }) => {
			// Away from the page of the entry first: with the next read it has none.
			await onDeleted?.();
			setDeleting(null);
			await refresh();
			toast.success(`${learningKindName(entry.kind)} deleted`);
		},
		// The dialog says why.
		onError: refresh,
	});

	const pendingKeys = usePendingMutationIds(mutationKey, (variables) =>
		pathString(variables, "key"),
	);
	return {
		pendingKeys,
		isChangingState: changeState.isPending,
		isChoosingCompetencies: chooseCompetencies.isPending,
		onSetState: setState,
		/** Answers whether the change is saved. */
		onSetCompetencies: async ({ key }: ManagedEntry, change: ListChange) =>
			chooseCompetencies
				.mutateAsync({ path: { workspaceSlug, key }, body: change })
				.then(() => true)
				.catch(() => false),
		onDelete: (entry: ManagedEntry) => {
			remove.reset();
			setDeleting(entry);
		},
		deleteDialog: {
			entry: deleting,
			pending: remove.isPending,
			failure: deleteFailure(remove.error),
			onConfirm: (entry) => remove.mutate({ path: { workspaceSlug, key: entry.key }, entry }),
			onArchive: (entry) => {
				setDeleting(null);
				setState(entry, "ARCHIVED");
			},
			onClose: () => setDeleting(null),
		} satisfies DeleteLearningEntryDialogProps,
	};
}
