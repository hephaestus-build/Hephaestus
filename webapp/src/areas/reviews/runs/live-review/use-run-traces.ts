import { useQueries } from "@tanstack/react-query";
import { getMyRunPageOptions } from "@/api/@tanstack/react-query.gen";
import { calibrationWorkflow } from "@/api/sdk.gen";
import { runGraph, workflowGraph } from "@/areas/reviews/workflows/admin/workflow-graph";
import { problemKeepsLastRead } from "@/lib/problem-detail";
import type { ReviewRuns } from "./live-review-data";
import { runTrace, type RunFeed, type RunTrace } from "./run-trace";
import type { LiveReviewAddress, LiveReviewRead } from "./use-live-review";
import { useRunJournals } from "./use-run-journal";

export interface RunTraces extends ReviewRuns {
	runs: readonly RunTrace[];
	feeds: readonly RunFeed[];
}

/** The workflow runs of one review with their steps, each kept current by its live stream. */
export function useRunTraces(
	{ workspaceSlug, reviewId, own }: LiveReviewAddress,
	{ review, runs: shown }: Pick<LiveReviewRead, "review" | "runs">,
): RunTraces {
	const pages = useQueries({
		queries: shown.map((row) => ({
			...getMyRunPageOptions({ path: { workspaceSlug, review: reviewId, run: row.run } }),
			enabled: own,
			gcTime: 0,
			retry: false,
		})),
	});
	// A published workflow version does not change.
	const definitions = useQueries({
		queries: shown.map(({ workflow, version }) => ({
			// oxlint-disable-next-line hephaestus/no-manual-query-key -- The read of a workflow version is a POST. The generator gives it a mutation and no key.
			queryKey: ["workflow-version", workspaceSlug, workflow, version],
			enabled: !own && workflow !== undefined && version !== undefined,
			staleTime: Infinity,
			retry: false,
			queryFn: async ({ signal }: { signal: AbortSignal }) => {
				const { data } = await calibrationWorkflow({
					path: { workspaceSlug },
					body: { workflow: workflow ?? "", version: version ?? "" },
					signal,
					throwOnError: true,
				});
				return data;
			},
		})),
	});
	const { journals, paused } = useRunJournals(
		workspaceSlug,
		reviewId,
		shown.map((row, index) => ({
			run: row.run,
			enabled:
				!own ||
				(pages[index]?.isError !== true && pages[index]?.data?.availability === "available"),
		})),
		own,
	);

	// The history expired, was deleted, or is refused. Then the page also drops what it read before.
	const unavailable = shown.map((_, index) => {
		const availability = pages[index]?.data?.availability;
		return (
			(availability !== undefined && availability !== "available") ||
			[journals[index], pages[index]].some(
				(read) => read?.isError === true && !problemKeepsLastRead(read.error),
			)
		);
	});
	const unread = shown.map(
		(_, index) =>
			unavailable[index] === true ||
			(journals[index]?.data === undefined &&
				(journals[index]?.isError === true || pages[index]?.isError === true)),
	);
	const feeds = shown.map((summary, index): RunFeed => {
		const definition = definitions[index]?.data;
		const graph = own
			? runGraph.safeParse(pages[index]?.data?.graph).data
			: workflowGraph.safeParse(definition?.graph).data;
		return {
			summary,
			events: unavailable[index] === true ? [] : (journals[index]?.data ?? []),
			graph,
			version: definition?.versions.find((item) => item.id === summary.version)?.version,
		};
	});
	const failed = [...journals, ...pages].find(
		(read) => read.isError && problemKeepsLastRead(read.error),
	);
	return {
		feeds,
		runs:
			review === undefined
				? []
				: feeds.map((feed, index) => {
						const trace = runTrace(feed, review, !own);
						return unread[index] === true
							? { ...trace, run: { ...trace.run, steps: [] }, unread: true }
							: trace;
					}),
		unavailable: unavailable.filter(Boolean).length,
		failure: failed && {
			read: !unread.includes(true),
			error: failed.error,
			pending: failed.isFetching,
			onRetry: () => {
				void failed.refetch();
			},
		},
		reconnecting: paused,
		stoppable: shown[pages.findIndex((page) => page.data?.canStop === true)]?.run,
	};
}
