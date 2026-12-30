import { queryOptions, skipToken, useQueries, useQuery } from "@tanstack/react-query";
import { getWorkItemOptions } from "@/api/@tanstack/react-query.gen";
import type { GetWorkItemResponse } from "@/api/types.gen";
import type { OwnItem } from "@/integrations/define-integration";
import { byProvider } from "@/integrations/registry";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** Whether the tool answered with its own read, and not the lookup that all tools share. */
export function isOwnItem(opened: GetWorkItemResponse | OwnItem): opened is OwnItem {
	return "detail" in opened;
}

interface ItemPath {
	workspaceSlug: string;
	itemId: string;
}

/** The tool's own read of the item, once the lookup says which tool has it. */
function ownItemOptions(path: ItemPath, lookup: GetWorkItemResponse | undefined) {
	const provider = lookup?.item.reference.origin.provider;
	const read = provider === undefined ? undefined : byProvider.get(provider)?.item;
	return queryOptions<OwnItem>({
		// oxlint-disable-next-line hephaestus/no-manual-query-key -- Each tool has its own operation, and the extension loads the tools without the generated client.
		queryKey: ["own-item", provider, path],
		queryFn: read ? async ({ signal }) => read(path, signal) : skipToken,
		gcTime: 0,
	});
}

/**
 * One item. The address has only its id, so a lookup says which tool has it. A tool with its own
 * read then answers everything that the page shows, and nothing of the lookup is shown beside it.
 */
export function useOpenedItem(workspaceSlug: string, itemId: string) {
	const path = { workspaceSlug, itemId };
	const options = getWorkItemOptions({ path });
	// Each visit checks access to the discussion and the reader’s own review again.
	const lookup = useQuery({ ...options, staleTime: 0, gcTime: 0 });
	useQueryReadRefusal(options.queryKey, lookup.isError, lookup.error);
	const ownOptions = ownItemOptions(path, lookup.isFetchedAfterMount ? lookup.data : undefined);
	const own = useQuery({ ...ownOptions, staleTime: 0 });
	useQueryReadRefusal(ownOptions.queryKey, own.isError, own.error);
	return ownOptions.queryFn === skipToken ? lookup : own;
}

/** The answers that the levels of these items fetched. Reads nothing itself. */
export function useOpenedItems(workspaceSlug: string, itemIds: readonly string[]) {
	const lookups = useQueries({
		queries: itemIds.map((itemId) => ({
			...getWorkItemOptions({ path: { workspaceSlug, itemId } }),
			enabled: false,
			gcTime: 0,
		})),
	});
	const ownOptions = itemIds.map((itemId, index) =>
		ownItemOptions({ workspaceSlug, itemId }, lookups[index]?.data),
	);
	const own = useQueries({
		queries: ownOptions.map((options) => ({ ...options, enabled: false })),
	});
	return (itemId: string) => {
		const index = itemIds.indexOf(itemId);
		// The own read can refuse what the lookup still named, so its item never falls back to the lookup.
		return ownOptions[index]?.queryFn === skipToken ? lookups[index]?.data : own[index]?.data;
	};
}
