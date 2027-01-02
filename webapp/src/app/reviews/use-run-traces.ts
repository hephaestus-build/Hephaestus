import { problemKeepsLastRead } from "@/lib/problem-detail";
import { useWorkflowVersions } from "@/modules/evaluation/runs/use-workflow-versions";
import {
	runTrace,
	type RunFeed,
	type RunTrace,
	type TracedReview,
} from "@/modules/evaluation/traces/run-trace";
import type { LiveReviewAddress, ReviewRuns } from "@/modules/reviews/runs/shared/live-review";
import { useOwnRunPages } from "@/modules/reviews/runs/use-own-run-pages";
import { useRunJournals } from "@/modules/reviews/runs/use-run-journal";
import { runGraph, workflowGraph } from "@/modules/reviews/workflows/shared/workflow-graph";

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
