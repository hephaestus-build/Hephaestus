import {
	getFigJamInsightsOptions,
	listFigJamBoardsInfiniteOptions,
	listFigmaFilesInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { getFigJamBoard, getFigmaFile } from "@/api/sdk.gen";
import type {
	GetFigJamInsightsData,
	ListFigJamBoardsData,
	ListFigmaFilesData,
} from "@/api/types.gen";

interface ItemPath {
	workspaceSlug: string;
	itemId: string;
}

export async function readFigmaFile(path: ItemPath, signal: AbortSignal) {
	const { data } = await getFigmaFile({ path, signal, throwOnError: true });
	return data;
}

/** The reader's own submission of a board. */
export async function readFigJamBoard(path: ItemPath, signal: AbortSignal) {
	const { data } = await getFigJamBoard({ path, signal, throwOnError: true });
	return data;
}

export const boardInsights = (workspaceSlug: string, query: GetFigJamInsightsData["query"]) =>
	getFigJamInsightsOptions({ path: { workspaceSlug }, query });

export const boardPages = (workspaceSlug: string, query: ListFigJamBoardsData["query"]) =>
	listFigJamBoardsInfiniteOptions({ path: { workspaceSlug }, query });

export const filePages = (workspaceSlug: string, query: ListFigmaFilesData["query"]) =>
	listFigmaFilesInfiniteOptions({ path: { workspaceSlug }, query });
