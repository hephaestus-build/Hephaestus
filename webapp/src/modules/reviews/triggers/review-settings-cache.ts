import { queryOptions } from "@tanstack/react-query";

import {
	getReviewSettingsOptions,
	listReviewBatchesOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ListReviewBatchesData } from "@/api/types.gen";

const ACTIVE_BATCH_POLL_MS = 15_000;

/** When Hephaestus reviews work in the workspace, and what it reviews. */
export const reviewSettingsOptions = (workspaceSlug: string) =>
	getReviewSettingsOptions({ path: { workspaceSlug } });

/** The review batches of one origin, read again while one of them is not finished. */
export const reviewBatchesOptions = (
	workspaceSlug: string,
	origin: NonNullable<ListReviewBatchesData["query"]>["origin"],
) =>
	queryOptions({
		...listReviewBatchesOptions({ path: { workspaceSlug }, query: { origin } }),
		refetchInterval: (query) =>
			query.state.data?.content.some(
				(batch) => batch.status === "RUNNING" || batch.status === "PAUSED",
			) === true
				? ACTIVE_BATCH_POLL_MS
				: false,
	});
