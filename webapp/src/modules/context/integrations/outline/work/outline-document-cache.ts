import {
	getOutlineComparisonOptions,
	getOutlineInsightsOptions,
	listOutlineReadableCollectionsOptions,
	listOutlineDocumentsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { getOutlineDocument } from "@/api/sdk.gen";
import type {
	GetOutlineComparisonData,
	GetOutlineInsightsData,
	ListOutlineDocumentsData,
} from "@/api/types.gen";

export async function readOutlineDocument(
	path: { workspaceSlug: string; itemId: string },
	signal: AbortSignal,
) {
	const { data } = await getOutlineDocument({ path, signal, throwOnError: true });
	return data;
}

export const documentComparison = (
	path: GetOutlineComparisonData["path"],
	query: GetOutlineComparisonData["query"],
) => getOutlineComparisonOptions({ path, query });

export const documentInsights = (workspaceSlug: string, query: GetOutlineInsightsData["query"]) =>
	getOutlineInsightsOptions({ path: { workspaceSlug }, query });

export const readableCollections = (workspaceSlug: string) =>
	listOutlineReadableCollectionsOptions({ path: { workspaceSlug } });

export const documentPages = (workspaceSlug: string, query: ListOutlineDocumentsData["query"]) =>
	listOutlineDocumentsInfiniteOptions({ path: { workspaceSlug }, query });
