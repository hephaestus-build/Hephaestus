import {
	getSlackInsightsOptions,
	listReadableSlackChannelsOptions,
	listSlackThreadsInfiniteOptions,
} from "@/api/@tanstack/react-query.gen";
import { getSlackThread } from "@/api/sdk.gen";
import type { ListSlackThreadsData, GetSlackInsightsData } from "@/api/types.gen";

export async function readSlackThread(
	path: { workspaceSlug: string; itemId: string },
	signal: AbortSignal,
) {
	const { data } = await getSlackThread({ path, signal, throwOnError: true });
	return data;
}

export const slackThreads = (workspaceSlug: string, query: ListSlackThreadsData["query"]) =>
	listSlackThreadsInfiniteOptions({ path: { workspaceSlug }, query });

export const slackInsights = (workspaceSlug: string, query: GetSlackInsightsData["query"]) =>
	getSlackInsightsOptions({ path: { workspaceSlug }, query });

export const readableChannels = (workspaceSlug: string) =>
	listReadableSlackChannelsOptions({ path: { workspaceSlug } });
