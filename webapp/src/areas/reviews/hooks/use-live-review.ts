import { useQueries, useQuery } from "@tanstack/react-query";
import {
	getMyReviewOptions,
	getMyRunPageOptions,
	getOwnCheckOptions,
	getReviewOptions,
	getReviewCheckOptions,
} from "@/api/@tanstack/react-query.gen";
import { calibrationWorkflow } from "@/api/sdk.gen";
import {
	liveReview,
	type RecordedResult,
	type RunFeed,
} from "@/areas/reviews/runs/live-review/live-review-data";
import type { LiveReviewState } from "@/areas/reviews/runs/live-review/LiveReview";
import { runGraph, workflowGraph } from "@/areas/reviews/workflows/admin/workflow-graph";
import { problemKeepsLastRead } from "@/lib/problem-detail";
import { useEvidenceReads } from "@/runtime/tanstack-query/use-evidence-read";
import { useRunJournals } from "./use-run-journal";

export interface LiveReviewAddress {
	workspaceSlug: string;
	reviewId: string;
	/** The reader looks at a review of their own work, through their own reads. */
	own: boolean;
	/** Only this run of the review. */
	run?: string;
}

/**
 * One Hephaestus review with its workflow runs, read live.
 *
 * `absent` says that the review has no workflow run that the reader may see: an earlier review, or
 * one that is not operational. The host then shows the review without its runs.
 */
export function useLiveReview({ workspaceSlug, reviewId, own, run }: LiveReviewAddress) {
	const path = { workspaceSlug, reviewId };
	const fresh = { gcTime: 0, staleTime: 0, retry: false };
	const personal = useQuery({ ...getMyReviewOptions({ path }), ...fresh, enabled: own });
	const operational = useQuery({ ...getReviewOptions({ path }), ...fresh, enabled: !own });
	const query = own ? personal : operational;
	const review = query.data;
	const shown =
		review === undefined || ("audience" in review && review.audience !== "OPERATIONAL")
			? []
			: review.runs.filter(
					(row) =>
						(run === undefined || run === row.run) &&
						// The steps of a conversation are private. An operational reader never reads them.
						(own || row.kind === "review" || row.kind === "test"),
				);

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

	const recorded = [...new Set((review?.outcomes ?? []).flatMap((item) => item.checkId ?? []))];
	// A recorded Check holds quotes from the work.
	const ownChecks = useEvidenceReads(
		recorded.map((checkId) => ({
			...getOwnCheckOptions({ path: { workspaceSlug, checkId } }),
			enabled: own,
		})),
	);
	const reviewChecks = useEvidenceReads(
		recorded.map((checkId) => ({
			...getReviewCheckOptions({ path: { workspaceSlug, checkId } }),
			enabled: !own,
		})),
	);
	const checks = new Map<string, RecordedResult>();
	for (const [index, checkId] of recorded.entries()) {
		const result = (own ? ownChecks : reviewChecks)[index];
		if (result?.reviewId === reviewId) {
			checks.set(checkId, result);
		}
	}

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
	// Without the history of its run, a practice without a recorded outcome would read as waiting or
	// skipped.
	const unread = new Set(
		shown.flatMap((row, index) =>
			unavailable[index] === true ||
			(journals[index]?.data === undefined &&
				(journals[index]?.isError === true || pages[index]?.isError === true))
				? [row.run]
				: [],
		),
	);
	let state: LiveReviewState = { status: "loading" };
	let histories: ReturnType<typeof liveReview>["histories"] = new Map();
	if (query.isError) {
		state = {
			status: "error",
			error: query.error,
			pending: query.isFetching,
			onRetry: () => {
				void query.refetch();
			},
		};
	} else if (review !== undefined && shown.length > 0) {
		const built = liveReview({ review, feeds, checks, costs: !own });
		state = {
			status: "ready",
			review: {
				...built.data,
				checks: built.data.checks.filter(
					(check) => check.outcome !== undefined || !unread.has(check.run),
				),
				runs: built.data.runs.map((item) => (unread.has(item.id) ? { ...item, steps: [] } : item)),
			},
			unavailableRuns: unavailable.filter(Boolean).length,
			runsFailure: failed && {
				read: unread.size === 0,
				error: failed.error,
				pending: failed.isFetching,
				onRetry: () => {
					void failed.refetch();
				},
			},
		};
		({ histories } = built);
	}
	return {
		state,
		absent:
			(query.isError && query.data === undefined) || (review !== undefined && shown.length === 0),
		review,
		feeds,
		histories,
		reconnecting: paused,
		/** The run through which the reader may stop the review. */
		stoppable: shown[pages.findIndex((page) => page.data?.canStop === true)]?.run,
	};
}
