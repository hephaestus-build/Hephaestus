import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";

import {
	getOfferedLearningOptions,
	listOfferedLearningOptions,
} from "@/api/@tanstack/react-query.gen";
import { takeFromLearningCatalog } from "@/api/sdk.gen";
import { PageBack } from "@/components/patterns/details/PageBack";
import { combinePanelStates, panelState, queryLoadState } from "@/lib/panel-state";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

import { always, type CatalogRef, type OfferedLearning } from "./learning-api";
import { TakeFromCatalogPage } from "./TakeFromCatalogPage";
import { useEntryActions } from "./use-entry-actions";
import { useLearningRefresh, useManagedEntries } from "./use-managed-entries";

/** Learning > Manage > Take from the catalog. */
export function TakeFromCatalogContainer({ workspaceSlug }: { workspaceSlug: string }) {
	const path = { workspaceSlug };
	const { refresh } = useLearningRefresh(workspaceSlug);
	const { pendingKeys, onSetState } = useEntryActions(workspaceSlug);
	const [reading, setReading] = useState<CatalogRef | null>(null);

	const catalog = useQuery(listOfferedLearningOptions({ path }));
	// The catalog calls an archived entry taken. Only the list of the workspace says that it is archived.
	const entries = useManagedEntries(workspaceSlug);
	const offered = useQuery({
		...getOfferedLearningOptions({ path: { ...path, key: reading?.key ?? "" } }),
		enabled: reading !== null,
	});

	const take = useMutation({
		mutationFn: async ({ key, offeredTag }: OfferedLearning) =>
			takeFromLearningCatalog({
				path: { ...path, key },
				body: { offeredTag },
				throwOnError: true,
			}),
		onSuccess: async (_, { text }) => {
			await refresh();
			setReading(null);
			toast.success(`“${text.name}” added to Learning`, {
				description: "Members see it now.",
			});
		},
		onError: async (error, { text }) => {
			await refresh();
			// The sheet shows the new text and asks for a second look.
			if (!isProblemType(error, "changed-since-shown")) {
				toast.error(`We could not take “${text.name}”`, { description: problemDetailOf(error) });
			}
		},
	});
	const [restoringKey = null] = pendingKeys;

	const loaded = combinePanelStates([queryLoadState(catalog), queryLoadState(entries)]);
	return (
		<TakeFromCatalogPage
			back={
				<PageBack
					parent={{
						path: `/w/${encodeURIComponent(workspaceSlug)}/admin/learning`,
						name: "Learning",
					}}
				/>
			}
			state={loaded.status === "ready" ? { ...loaded, items: always(catalog.data ?? []) } : loaded}
			pendingKey={take.isPending ? take.variables.key : restoringKey}
			onTake={(text) => take.mutate(text)}
			archivedKeys={
				new Set(entries.data?.filter(({ state }) => state === "ARCHIVED").map(({ key }) => key))
			}
			onRestore={(entry) => onSetState(entry, "ACTIVE")}
			reading={
				reading && {
					entry: reading,
					text: panelState(offered, (data) => ({
						status: "ready" as const,
						offered: always(data),
					})),
				}
			}
			onRead={setReading}
			onCloseReading={() => setReading(null)}
		/>
	);
}
