import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { Link, useNavigate } from "@tanstack/react-router";
import { useState } from "react";

import {
	createLearningEntryMutation,
	listManagedEntriesQueryKey,
	listOfferedLearningOptions,
	setCompetencyMaterialMutation,
	setCompetencyOrderMutation,
	updateCompetencyLookMutation,
} from "@/api/@tanstack/react-query.gen";
import type { CatalogItem, ManagedLearningEntry } from "@/api/types.gen";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { lastReadState, readRetry } from "@/lib/panel-state";

import { DeleteLearningEntryDialog } from "./DeleteLearningEntryDialog";
import { always, type LearningRef } from "./learning-api";
import { competenciesOf } from "./learning-words";
import { LearningManagePage } from "./LearningManagePage";
import { NewLearningEntryDialog, type NewLearningEntry } from "./NewLearningEntryDialog";
import { entryWriteKey, useEntryActions } from "./use-entry-actions";
import { useLearningRefresh, useManagedEntries } from "./use-managed-entries";

/** Of each practice that the workspace took: its competencies in the catalog that the workspace did not take. */
function competenciesNotTaken(items: readonly CatalogItem[]): Map<string, string[]> {
	const missing = new Map<string, string[]>();
	for (const item of always([...items])) {
		if (item.taken) {
			continue;
		}
		for (const practice of item.material.filter(({ taken }) => taken)) {
			missing.set(practice.key, [...(missing.get(practice.key) ?? []), item.name]);
		}
	}
	return missing;
}

/** The entries with a new order, for the time until the server answers. */
function withCompetencyOrder(entries: ManagedLearningEntry[], order: readonly string[]) {
	return entries.map((entry) => {
		const position = order.indexOf(entry.key);
		return position === -1 ? entry : { ...entry, position };
	});
}

function withMaterialOrder(
	entries: ManagedLearningEntry[],
	competencyKey: string,
	order: readonly string[],
) {
	return entries.map((entry) =>
		entry.key === competencyKey
			? {
					...entry,
					material: order.flatMap((key) => entry.material.filter((ref) => ref.key === key)),
				}
			: entry,
	);
}

/** Learning > Manage: the list, and the dialogs that start and delete an entry. */
export function LearningManageContainer({
	workspaceSlug,
	nameFilter,
	onNameFilterChange,
}: {
	workspaceSlug: string;
	nameFilter: string;
	onNameFilterChange: (nameFilter: string) => void;
}) {
	const path = { workspaceSlug };
	const navigate = useNavigate();
	const queryClient = useQueryClient();
	const { refresh, reportRefusal } = useLearningRefresh(workspaceSlug);
	const { pendingKeys, deleteDialog, onSetState, onSetCompetencies, onDelete } =
		useEntryActions(workspaceSlug);
	const [creating, setCreating] = useState<{ kind: NewLearningEntry["kind"]; open: boolean }>({
		kind: "PRACTICE",
		open: false,
	});

	const read = useManagedEntries(workspaceSlug);
	// A failed read of the catalog costs one remark under a practice, so the page does not report it.
	const offered = useQuery({
		...listOfferedLearningOptions({ path }),
		select: competenciesNotTaken,
	});

	const listKey = listManagedEntriesQueryKey({ path });
	const showAtOnce = async (
		change: (entries: ManagedLearningEntry[]) => ManagedLearningEntry[],
	) => {
		// A read that started before the change would put the old order back.
		await queryClient.cancelQueries({ queryKey: listKey });
		queryClient.setQueryData<ManagedLearningEntry[]>(
			listKey,
			(entries) => entries && change(entries),
		);
	};
	const orderCompetencies = useMutation({
		...setCompetencyOrderMutation(),
		onMutate: async ({ body }) => showAtOnce((entries) => withCompetencyOrder(entries, body.to)),
		onSuccess: refresh,
		onError: reportRefusal("We could not save the order"),
	});
	const orderMaterial = useMutation({
		...filedUnder(entryWriteKey(workspaceSlug), setCompetencyMaterialMutation()),
		onMutate: async ({ path: { key }, body }) =>
			showAtOnce((entries) => withMaterialOrder(entries, key, body.to)),
		onSuccess: refresh,
		onError: reportRefusal("We could not save the order"),
	});
	const setLook = useMutation({
		...filedUnder(entryWriteKey(workspaceSlug), updateCompetencyLookMutation()),
		onSuccess: refresh,
		onError: reportRefusal("We could not change the mark"),
	});
	const create = useMutation({
		...createLearningEntryMutation(),
		onSuccess: refresh,
		onError: async (error, { body }) =>
			reportRefusal(
				body.kind === "COMPETENCY"
					? "We could not create the competency"
					: "We could not create the practice",
			)(error),
	});

	const entries = read.data ?? [];
	const entryLink = ({ key }: LearningRef) => (
		<Link to="/w/$workspaceSlug/admin/learning/entries/$key" params={{ workspaceSlug, key }} />
	);
	return (
		<>
			<LearningManagePage
				state={lastReadState(read, (data) => ({
					status: "ready" as const,
					entries: data,
					refreshFailure: read.isError ? { error: read.error, ...readRetry(read) } : undefined,
				}))}
				pending={{ competencyOrder: orderCompetencies.isPending, keys: pendingKeys }}
				nameFilter={nameFilter}
				onNameFilterChange={onNameFilterChange}
				missingCompetencies={offered.data ?? new Map()}
				entryLink={entryLink}
				releasesLink={<Link to="/w/$workspaceSlug/admin/learning/releases" params={path} />}
				catalogLink={<Link to="/w/$workspaceSlug/admin/learning/catalog" params={path} />}
				onCreate={(kind) => setCreating({ kind, open: true })}
				onOrderCompetencies={(body) => orderCompetencies.mutate({ path, body })}
				onOrderMaterial={({ key }, body) =>
					orderMaterial.mutate({ path: { workspaceSlug, key }, body })
				}
				onSetCompetencies={onSetCompetencies}
				onSetLook={({ key, icon, color }, look) =>
					setLook.mutate({
						path: { workspaceSlug, key },
						body: { icon: look.icon ?? icon, color: look.color ?? color },
					})
				}
				onSetState={onSetState}
				onDelete={onDelete}
			/>
			<NewLearningEntryDialog
				kind={creating.kind}
				open={creating.open}
				competencies={competenciesOf(entries)}
				keysInUse={new Set(entries.map(({ key }) => key))}
				pending={create.isPending}
				onOpenChange={(open) => setCreating((current) => ({ ...current, open }))}
				onCreate={async ({ kind, key, name, competencies }) => {
					const created = await create
						.mutateAsync({
							path,
							body: {
								kind,
								key,
								competencies,
								icon: null,
								color: null,
								content: { name, summary: "", page: null, pictures: [] },
							},
						})
						.then(() => true)
						.catch(() => false);
					if (created) {
						await navigate({
							to: "/w/$workspaceSlug/admin/learning/entries/$key",
							params: { workspaceSlug, key },
						});
					}
					return created;
				}}
			/>
			<DeleteLearningEntryDialog {...deleteDialog} />
		</>
	);
}
