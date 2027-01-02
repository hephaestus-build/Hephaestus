import { queryOptions, skipToken, useQueries, useQuery } from "@tanstack/react-query";
import { getWorkItemOptions } from "@/api/@tanstack/react-query.gen";
import type { GetWorkItemResponse } from "@/api/types.gen";
import type { OwnItem, OwnItemRead } from "@/domain/integrations/contract/define-integration";
import { typeOfReference, workTypeOfKind } from "@/domain/integrations/registry";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** One item as its page reads it: the answer that all tools share, or the tool's own. */
export type OpenedItem = GetWorkItemResponse | OwnItem;

/** Whether the tool answered with its own read, and not the lookup that all tools share. */
export function isOwnItem(opened: OpenedItem): opened is OwnItem {
	return "detail" in opened;
}

interface ItemPath {
	workspaceSlug: string;
	itemId: string;
}

/** An item as an address names it: its id, and its type where the link knew it. */
export interface OpenedItemKey {
	id: string;
	type?: string;
}

/** The tools that have a read of their own, by provider. Who joins the tools gives them. */
export type OwnItemReads = ReadonlyMap<string, OwnItemRead>;

/** The tool that the type of an address names, if that tool has its own read. */
function toolOfType(reads: OwnItemReads, type: string | undefined) {
	const provider = type === undefined ? undefined : workTypeOfKind(type)?.provider;
	return provider !== undefined && reads.has(provider) ? provider : undefined;
}

/** The tool's own read of the item, once the address or the lookup says which tool has it. */
function ownItemOptions(
	reads: OwnItemReads,
	path: ItemPath,
	provider: string | undefined,
	type?: string,
) {
	const read = provider === undefined ? undefined : reads.get(provider);
	return queryOptions<OwnItem>({
		// oxlint-disable-next-line hephaestus/no-manual-query-key -- Each tool has its own operation. This key names the tool instead, for the page and the levels over it.
		queryKey: ["own-item", provider, path, type],
		queryFn: read ? async ({ signal }) => read(path, signal, type) : skipToken,
		gcTime: 0,
	});
}

/**
 * One item. A tool with its own read answers everything that the page shows. The type in the
 * address names that tool, so its read is the only one. An address without a type has only the id:
 * a lookup then says which tool has the item, and nothing of the lookup is shown beside the tool's
 * own answer.
 */
export function useOpenedItem(
	reads: OwnItemReads,
	workspaceSlug: string,
	itemId: string,
	type?: string,
) {
	const path = { workspaceSlug, itemId };
	const named = toolOfType(reads, type);
	const options = getWorkItemOptions({ path });
	// Each visit checks access to the discussion and the reader’s own review again.
	const lookup = useQuery({ ...options, staleTime: 0, gcTime: 0, enabled: named === undefined });
	useQueryReadRefusal(options.queryKey, lookup.isError, lookup.error);
	const ownOptions = ownItemOptions(
		reads,
		path,
		named ?? (lookup.isFetchedAfterMount ? lookup.data?.item.reference.origin.provider : undefined),
		named === undefined ? lookup.data && typeOfReference(lookup.data.item.reference) : type,
	);
	const own = useQuery({ ...ownOptions, staleTime: 0 });
	useQueryReadRefusal(ownOptions.queryKey, own.isError, own.error);
	return ownOptions.queryFn === skipToken ? lookup : own;
}

/** The answers that the levels of these items fetched. Reads nothing itself. */
export function useOpenedItems(
	reads: OwnItemReads,
	workspaceSlug: string,
	items: readonly OpenedItemKey[],
) {
	const lookups = useQueries({
		queries: items.map(({ id }) => ({
			...getWorkItemOptions({ path: { workspaceSlug, itemId: id } }),
			enabled: false,
			gcTime: 0,
		})),
	});
	const ownOptions = items.map(({ id, type }, index) => {
		const lookup = lookups[index]?.data?.item.reference;
		const named = toolOfType(reads, type);
		return ownItemOptions(
			reads,
			{ workspaceSlug, itemId: id },
			named ?? lookup?.origin.provider,
			named === undefined ? lookup && typeOfReference(lookup) : type,
		);
	});
	const own = useQueries({
		queries: ownOptions.map((options) => ({ ...options, enabled: false })),
	});
	return (itemId: string) => {
		const index = items.findIndex(({ id }) => id === itemId);
		// The own read can refuse what the lookup still named, so its item never falls back to the lookup.
		return ownOptions[index]?.queryFn === skipToken ? lookups[index]?.data : own[index]?.data;
	};
}
