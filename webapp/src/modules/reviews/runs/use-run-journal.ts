import { useQueries, useQueryClient, type QueryClient } from "@tanstack/react-query";
import { useEffect, useEffectEvent, useState } from "react";
import { getRunPageQueryKey, listRunEventsQueryKey } from "@/api/@tanstack/react-query.gen";
import { listRunEvents } from "@/api/sdk.gen";
import type { RunEvent } from "@/api/types.gen";
import environment from "@/environment";
import { openEventStream } from "@/lib/event-stream";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";

interface JournalAddress {
	workspaceSlug: string;
	run: string;
}

function journalOptions(client: QueryClient, address: JournalAddress, enabled: boolean) {
	const { workspaceSlug, run } = address;
	const key = journalKey(address);
	return {
		queryKey: key,
		enabled,
		gcTime: 0,
		retry: retryQuery,
		queryFn: async ({ signal }: { signal: AbortSignal }) => {
			const rows = [...(client.getQueryData<RunEvent[]>(key) ?? [])];
			let cursor = rows.at(-1)?.position.toString();
			do {
				const { data } = await listRunEvents({
					path: { workspaceSlug, run },
					query: { cursor, size: 100 },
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
	address: JournalAddress,
	onPausedChange: (paused: boolean) => void,
	readReview: () => Promise<void>,
) {
	const { workspaceSlug, run } = address;
	const base = `${environment.serverUrl}/workspaces/${encodeURIComponent(workspaceSlug)}/runs/${encodeURIComponent(run)}`;
	const read = async () => {
		await Promise.all([
			readReview(),
			// Only the page of the person whose work it is reads the run itself, so for an admin the first key finds nothing.
			...[getRunPageQueryKey({ path: { workspaceSlug, run } }), journalKey(address)].map(
				async (queryKey) => client.invalidateQueries({ queryKey }),
			),
		]);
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
			return client.getQueryState(journalKey(address))?.status !== "error";
		},
	});
	return () => {
		refresh.dispose();
		close();
	};
}

/**
 * The journals of the runs of one review, each kept current by the live stream of its run. `onChange`
 * reads the review again, which another part answers.
 */
export function useRunJournals(
	workspaceSlug: string,
	runs: readonly { run: string; enabled: boolean }[],
	onChange: () => Promise<void>,
) {
	const client = useQueryClient();
	const readReview = useEffectEvent(onChange);
	const [paused, setPaused] = useState<readonly string[]>([]);
	const journals = useQueries({
		queries: runs.map(({ run, enabled }) =>
			journalOptions(client, { workspaceSlug, run }, enabled),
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
			follow(
				client,
				{ workspaceSlug, run },
				(value) => {
					setPaused((current) =>
						value ? [...new Set([...current, run])] : current.filter((item) => item !== run),
					);
				},
				async () => readReview(),
			),
		);
		return () => {
			for (const close of closers) {
				close();
			}
		};
	}, [client, live, workspaceSlug]);
	// A stream that closed keeps no pause.
	const followed = live.split("\n");
	return { journals, paused: paused.some((run) => followed.includes(run)) };
}

function journalKey({ workspaceSlug, run }: JournalAddress) {
	return [...listRunEventsQueryKey({ path: { workspaceSlug, run } }), "journal"];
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
