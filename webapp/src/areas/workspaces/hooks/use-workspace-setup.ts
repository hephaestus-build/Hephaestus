import { useQuery, type UseQueryResult } from "@tanstack/react-query";

import {
	getConnectionSyncStatusOptions,
	getFeedbackModeRollupOptions,
	getIntegrationCatalogOptions,
	getWorkspaceOptions,
	listModelAssignmentsOptions,
	listPracticesOptions,
	listReviewsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { Workspace } from "@/api/types.gen";
import {
	type FirstReviewFact,
	type PracticeReviewsFact,
	type RepositoriesFact,
	repositoriesFact,
	type ReviewModelFact,
	setupUnreadable,
	type WorkspaceSetupFacts,
} from "@/areas/workspaces/admin/overview/workspace-setup";
import type { WorkspaceSetupSummaryState } from "@/areas/workspaces/admin/overview/WorkspaceSetupSummary";
import { reviewModelServes } from "@/components/practice-vocabulary/review-readiness";
import { combineReadFailures } from "@/lib/panel-state";
import { integrationDetail } from "@/lib/provider/integration-details";

/** A read that is in, or failed: either way its row can say something. A read never enabled is pending. */
function settled(query: UseQueryResult<unknown, unknown>): boolean {
	return query.isSuccess || query.isError;
}

/**
 * The data a fact may read: none once the query's last read failed. TanStack Query keeps the last
 * successful data through a failed refresh, and a fact built on it would claim what the server no
 * longer confirms.
 */
function fresh<TData>(query: UseQueryResult<TData, unknown>): TData | undefined {
	return query.isError ? undefined : query.data;
}

/** While the first sync is waiting or running, the summary reads the sync status again this often. */
export const SETUP_SYNC_POLL_MS = 15_000;

function inFlight(fact: RepositoriesFact): boolean {
	return fact.status === "waiting" || fact.status === "syncing";
}

function practiceReviewsFact(workspace: Workspace | undefined): PracticeReviewsFact {
	if (workspace === undefined) {
		return { status: "unknown" };
	}
	return workspace.practicesEnabled
		? {
				status: "on",
				automatic: workspace.practiceReviewEventEnabled,
				onRequest: workspace.practiceReviewRequestEnabled,
			}
		: { status: "off" };
}

/**
 * The facts of the setup summary, composed from the reads the admin pages already make. A read that
 * fails leaves its row unknown, never ready. For the admin Overview page only: a page that members
 * also open must not make admin reads, since one refused for a missing passkey confirmation sends
 * the reader away to confirm it.
 */
export function useWorkspaceSetup(
	workspaceSlug: string,
	{ enabled = true }: { enabled?: boolean } = {},
): WorkspaceSetupSummaryState {
	const path = { workspaceSlug };
	const workspaceQuery = useQuery({ ...getWorkspaceOptions({ path }), enabled });
	const catalogQuery = useQuery({ ...getIntegrationCatalogOptions({ path }), enabled });
	const finishedReviewsQuery = useQuery({
		...listReviewsOptions({
			path,
			query: { size: 1, kind: "ITEM", status: ["COMPLETE", "PARTIAL"] },
		}),
		enabled,
	});
	const workspace = fresh(workspaceQuery);
	const catalog = fresh(catalogQuery);
	const finishedReviews = fresh(finishedReviewsQuery);
	const firstProvider = finishedReviews?.content[0]?.item.provider;
	const source =
		workspace?.kind ??
		catalog?.find((candidate) => candidate.connectionState === "ACTIVE")?.kind ??
		firstProvider ??
		catalog?.find((candidate) => integrationDetail(candidate.kind).personalSetup !== undefined)
			?.kind;
	const entry = catalog?.find((candidate) => candidate.kind === source);
	const service = integrationDetail(source);
	const personal = service.personalSetup !== undefined;
	const showFeedbackMode = !personal && service.observationsOnly !== true;
	const connectionId = entry?.connectionState === "ACTIVE" ? entry.connectionId : undefined;
	// These pages poll while the first sync is waiting or running, and stop once the fact settles.
	const statusQuery = useQuery({
		...getConnectionSyncStatusOptions({
			path: { workspaceSlug, connectionId: connectionId ?? -1 },
		}),
		enabled: enabled && connectionId !== undefined,
		refetchInterval: (query) =>
			query.state.data !== undefined &&
			inFlight(repositoriesFact(catalog, source, query.state.data))
				? SETUP_SYNC_POLL_MS
				: false,
	});
	const practicesQuery = useQuery({ ...listPracticesOptions({ path }), enabled });
	const bindingsQuery = useQuery({ ...listModelAssignmentsOptions({ path }), enabled });
	const rollupQuery = useQuery({
		...getFeedbackModeRollupOptions({ path }),
		enabled:
			enabled &&
			settled(workspaceQuery) &&
			settled(catalogQuery) &&
			settled(finishedReviewsQuery) &&
			showFeedbackMode,
	});

	const queries: UseQueryResult<unknown, unknown>[] = [
		workspaceQuery,
		catalogQuery,
		...(connectionId === undefined ? [] : [statusQuery]),
		practicesQuery,
		bindingsQuery,
		...(showFeedbackMode ? [rollupQuery] : []),
		finishedReviewsQuery,
	];
	if (!enabled) {
		return { status: "loading" };
	}
	const failure = combineReadFailures(queries);
	if (failure?.pending === true) {
		return failure;
	}
	if (!queries.every(settled)) {
		return { status: "loading" };
	}

	const bindings = fresh(bindingsQuery);
	const reviewModel: ReviewModelFact =
		bindings === undefined
			? { status: "unknown" }
			: { status: "known", serves: reviewModelServes(bindings) };
	const finished = finishedReviews?.totalElements;
	let firstReview: FirstReviewFact = { status: "unknown" };
	if (finished !== undefined) {
		firstReview = finished > 0 ? { status: "done" } : { status: "none" };
	}
	const practices = fresh(practicesQuery);
	const rollup = fresh(rollupQuery);
	const facts: WorkspaceSetupFacts = {
		source,
		repositories: personal
			? { status: "paired", reviewed: firstProvider === source }
			: repositoriesFact(catalog, source, fresh(statusQuery)),
		practiceReviews: practiceReviewsFact(workspace),
		practices:
			practices === undefined
				? { status: "unknown" }
				: { status: "known", chosen: practices.length },
		reviewModel,
		feedbackMode: rollup === undefined ? { status: "unknown" } : { status: "known", ...rollup },
		firstReview,
	};
	if (failure !== undefined && setupUnreadable(facts)) {
		return failure;
	}
	return { status: "ready", facts };
}
