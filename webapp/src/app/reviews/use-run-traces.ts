import { useWorkflowVersions } from "@/areas/evaluation/runs/use-workflow-versions";
import type { LiveReviewAddress, ReviewRuns } from "@/areas/reviews/runs/live-review/live-review";
import {
	runTrace,
	type RunFeed,
	type RunTrace,
	type TracedReview,
} from "@/areas/reviews/runs/live-review/run-trace";
import { useRunJournals } from "@/areas/reviews/runs/live-review/use-run-journal";
import { useOwnRunPages } from "@/areas/reviews/runs/use-own-run-pages";
import { runGraph, workflowGraph } from "@/areas/reviews/workflows/admin/workflow-graph";
import { problemKeepsLastRead } from "@/lib/problem-detail";

export interface RunTraces extends ReviewRuns {
	runs: readonly RunTrace[];
	feeds: readonly RunFeed[];
}

/** The workflow runs of one review with their steps, each kept current by its live stream. */
export function useRunTraces(
	{ workspaceSlug, reviewId, own }: LiveReviewAddress,
	{
		review,
		runs: shown,
		readAgain,
	}: {
		review: TracedReview | undefined;
		runs: readonly RunFeed["summary"][];
		/** Reads the review again when one of its runs changes. */
		readAgain: () => Promise<void>;
	},
): RunTraces {
	const pages = useOwnRunPages(
		workspaceSlug,
		reviewId,
		shown.map((row) => row.run),
		own,
	);
	const definitions = useWorkflowVersions(workspaceSlug, shown, !own);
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
		readAgain,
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
