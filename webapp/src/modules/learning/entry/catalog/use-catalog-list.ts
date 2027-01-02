import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	listLearningCatalogOptions,
	listLearningCatalogQueryKey,
	setLearningCatalogOrderMutation,
} from "@/api/@tanstack/react-query.gen";
import type { LearningCatalogItem } from "@/api/types.gen";
import { pathString, usePendingMutationIds } from "@/lib/hooks/use-pending-mutation-ids";
import { lastReadState, readRetry } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { showLearningRefusal } from "@/modules/learning/entry/use-managed-entries";

import type { LearningCatalogPageProps } from "./LearningCatalogPage";
import { CATALOG_WRITE_KEY, useCatalogOffer, useCatalogRefresh } from "./use-catalog-writes";

/**
 * Every entry of the catalog, in the order of the server. `fresh` reads it again with the page, for a
 * host that says what the catalog does not have.
 */
export function useCatalogItems({ fresh = false } = {}) {
	const options = listLearningCatalogOptions();
	const read = useQuery({ ...options, ...(fresh && { staleTime: 0 }) });
	useQueryReadRefusal(options.queryKey, read.isError, read.error);
	return read;
}

/** What the list of the catalog reads and writes. An order shows at once, before the server answers. */
export function useCatalogList(): Pick<
	LearningCatalogPageProps,
	"state" | "pendingKeys" | "orderPending" | "onOrderCompetencies" | "onSetOffered"
> {
	const queryClient = useQueryClient();
	const { refreshList } = useCatalogRefresh();
	const { setOffered } = useCatalogOffer();
	const read = useCatalogItems();
	const order = useMutation({
		...setLearningCatalogOrderMutation(),
		onMutate: async ({ body: { to } }) => {
			const queryKey = listLearningCatalogQueryKey();
			// A read that started before the change would put the old order back.
			await queryClient.cancelQueries({ queryKey });
			queryClient.setQueryData<LearningCatalogItem[]>(queryKey, (items) => {
				const byKey = new Map(items?.map((item) => [item.key, item]));
				return (
					items && [
						...to.flatMap((key) => byKey.get(key) ?? []),
						...items.filter(({ key }) => !to.includes(key)),
					]
				);
			});
		},
		onSuccess: refreshList,
		onError: async (error) => {
			await refreshList();
			showLearningRefusal("We could not save the order", error);
		},
	});
	return {
		state: lastReadState(read, (items) => ({
			status: "ready" as const,
			items,
			refreshFailure: read.isError ? { error: read.error, ...readRetry(read) } : undefined,
		})),
		pendingKeys: usePendingMutationIds(CATALOG_WRITE_KEY, (variables) =>
			pathString(variables, "key"),
		),
		orderPending: order.isPending,
		onOrderCompetencies: (body) => order.mutate({ body }),
		onSetOffered: setOffered,
	};
}
