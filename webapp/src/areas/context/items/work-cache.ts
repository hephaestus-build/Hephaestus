import {
	listToolsOptions,
	listWorkItemsOptions,
	getWorkItemQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { ListWorkItemsData, GetWorkItemData } from "@/api/types.gen";

export const workspaceToolsOptions = (workspaceSlug: string) =>
	listToolsOptions({ path: { workspaceSlug } });

export const workList = (workspaceSlug: string, query: ListWorkItemsData["query"]) =>
	listWorkItemsOptions({ path: { workspaceSlug }, query });

export const workItemKey = (path: GetWorkItemData["path"]) => getWorkItemQueryKey({ path });
