import { useQueries, useQueryClient, type QueryClient } from "@tanstack/react-query";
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

interface JournalAddress {
	workspaceSlug: string;
	reviewId: string;
	run: string;
	own: boolean;
}

function journalOptions(client: QueryClient, address: JournalAddress, enabled: boolean) {
	const { workspaceSlug, reviewId, run, own } = address;
	const key = journalKey(workspaceSlug, reviewId, run, own);
	return {
		queryKey: key,
		enabled,
		gcTime: 0,
		retry: retryQuery,
		queryFn: async ({ signal }: { signal: AbortSignal }) => {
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
	};
}

/** Reads the review and the journal of one run again at each change that its live stream names. */
function follow(
	client: QueryClient,
	{ workspaceSlug, reviewId, run, own }: JournalAddress,
	onPausedChange: (paused: boolean) => void,
) {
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
		onPausedChange,
		canReconnect: async () => {
			await refresh.run();
			return client.getQueryState(journalKey(workspaceSlug, reviewId, run, own))?.status !== "error";
		},
	});
	return () => {
		refresh.dispose();
		close();
	};
}

/** The journals of the runs of one review, each kept current by the live stream of its run. */
export function useRunJournals(
	workspaceSlug: string,
	reviewId: string,
	runs: readonly { run: string; enabled: boolean }[],
	own: boolean,
) {
	const client = useQueryClient();
	const [paused, setPaused] = useState<readonly string[]>([]);
	const journals = useQueries({
		queries: runs.map(({ run, enabled }) =>
			journalOptions(client, { workspaceSlug, reviewId, run, own }, enabled),
		),
	});
	// A stream opens after the first read of its run, and closes when a read fails.
	const live = runs
		.filter(({ enabled }, index) => {
			const journal = journals[index];
			return enabled && journal?.isSuccess === true && !journal.isError;
		})
		.map(({ run }) => run)
		.join("\n");
	useEffect(() => {
		if (live === "") {
			return;
		}
		const closers = live.split("\n").map((run) =>
			follow(client, { workspaceSlug, reviewId, run, own }, (value) => {
				setPaused((current) =>
					value ? [...new Set([...current, run])] : current.filter((item) => item !== run),
				);
			}),
		);
		return () => {
			for (const close of closers) {
				close();
			}
		};
	}, [client, live, own, reviewId, workspaceSlug]);
	// A stream that closed keeps no pause.
	const followed = live.split("\n");
	return { journals, paused: paused.some((run) => followed.includes(run)) };
}

export function useRunJournal(
	workspaceSlug: string,
	reviewId: string,
	run: string,
	own: boolean,
	enabled: boolean,
) {
	const { journals, paused } = useRunJournals(workspaceSlug, reviewId, [{ run, enabled }], own);
	const [journal] = journals;
	if (!journal) {
		throw new Error("One run has one journal.");
	}
	return { ...journal, paused };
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
