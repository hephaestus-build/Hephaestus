import {
	adminCountAuthEventsOptions,
	adminListAuthEventsInfiniteOptions,
	adminListAuthEventsOptions,
} from "@/api/@tanstack/react-query.gen";
import { adminExportAuthEvents } from "@/api/sdk.gen";
import type {
	AdminCountAuthEventsData,
	AdminExportAuthEventsData,
	AdminListAuthEventsData,
} from "@/api/types.gen";

/** The newest sign-in and permission events, `size` of them. */
export const latestAuthEvents = (size: number) => adminListAuthEventsOptions({ query: { size } });

/** The sign-in and permission events under `query`, page after page. */
export const authEventPages = (query: AdminListAuthEventsData["query"]) =>
	adminListAuthEventsInfiniteOptions({ query });

export const authEventCount = (query: AdminCountAuthEventsData["query"]) =>
	adminCountAuthEventsOptions({ query });

/** The events under `query` as CSV. */
export const exportAuthEvents = async (query: AdminExportAuthEventsData["query"]) =>
	adminExportAuthEvents({ query });
