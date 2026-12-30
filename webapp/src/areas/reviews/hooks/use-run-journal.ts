import { useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import {
	listMyRunEventsQueryKey,
	listRunEventsQueryKey,
	getMyReviewQueryKey,
	getReviewQueryKey,
	getOwnReviewQueryKey,
	getMyRunPageQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { listMyRunEvents, listRunEvents } from "@/api/sdk.gen";
import type { RunEvent } from "@/api/types.gen";
import environment from "@/environment";
import { openEventStream } from "@/lib/event-stream";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";

export function useRunJournal(
	workspaceSlug: string,
	reviewId: string,
	run: string,
	own: boolean,
	enabled: boolean,
) {
	const client = useQueryClient();
	const [paused, setPaused] = useState(false);
	const key = journalKey(workspaceSlug, reviewId, run, own);
	const result = useQuery({
		queryKey: key,
		enabled,
		gcTime: 0,
		retry: retryQuery,
		queryFn: async ({ signal }) => {
			const rows = [...(client.getQueryData<RunEvent[]>(key) ?? [])];
			let cursor = rows.at(-1)?.position.toString();
			do {
				const query = { cursor, size: 100 };
				const { data } = own
					? await listMyRunEvents({
							path: { workspaceSlug, review: reviewId, run },
							query,
							signal,
							throwOnError: true,
						})
					: await listRunEvents({
							path: { workspaceSlug, run },
							query,
							signal,
							throwOnError: true,
						});
				for (const row of data.content) {
					if (row.position !== (rows.at(-1)?.position ?? 0) + 1) {
						throw new Error("The run history is incomplete.");
					}
					rows.push(row);
				}
				cursor = data.nextCursor;
			} while (cursor !== undefined);
			return rows;
		},
	});
	useEffect(() => {
		if (!enabled || result.isError || !result.isSuccess) {
			return;
		}
		const path = { workspaceSlug, reviewId };
		const prefix = own ? `my-reviews/${encodeURIComponent(reviewId)}/` : "";
		const base = `${environment.serverUrl}/workspaces/${encodeURIComponent(workspaceSlug)}/${prefix}runs/${encodeURIComponent(run)}`;
		const read = async () => {
			const keys = own
				? [
						getMyReviewQueryKey({ path }),
						getOwnReviewQueryKey({ path }),
						getMyRunPageQueryKey({ path: { workspaceSlug, review: reviewId, run } }),
					]
				: [getReviewQueryKey({ path })];
			await Promise.all(
				[...keys, journalKey(workspaceSlug, reviewId, run, own)].map(async (queryKey) =>
					client.invalidateQueries({ queryKey }),
				),
			);
		};
		// Do not cancel a slow journal read when several targets close together.
		const refresh = coalesce(read);
		const close = openEventStream(`${base}/live`, {
			events: {
				changed: () => {
					void refresh.run();
				},
			},
			onPausedChange: setPaused,
			canReconnect: async () => {
				await refresh.run();
				return (
					client.getQueryState(journalKey(workspaceSlug, reviewId, run, own))?.status !== "error"
				);
			},
		});
		return () => {
			refresh.dispose();
			close();
		};
	}, [client, enabled, own, reviewId, run, workspaceSlug, result.isError, result.isSuccess]);
	return { ...result, paused };
}

function journalKey(workspaceSlug: string, reviewId: string, run: string, own: boolean) {
	const pages = own
		? listMyRunEventsQueryKey({ path: { workspaceSlug, review: reviewId, run } })
		: listRunEventsQueryKey({ path: { workspaceSlug, run } });
	return [...pages, "journal"];
}

function coalesce(read: () => Promise<void>) {
	let generation = 0;
	let running: Promise<void> | undefined;
	let disposed = false;
	const run = async () => {
		generation += 1;
		running ??= (async () => {
			try {
				for (;;) {
					const before = generation;
					await read();
					if (disposed || generation === before) {
						break;
					}
				}
			} finally {
				running = undefined;
			}
		})();
		return running;
	};
	return {
		run,
		dispose() {
			disposed = true;
		},
	};
}
