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
import type { IntegrationCatalogEntry, Workspace } from "@/api/types.gen";
import {
	type FeedbackModeFact,
	type FirstReviewFact,
	type PracticeReviewsFact,
	type RepositoriesFact,
	repositoriesFact,
	type ReviewModelFact,
	setupUnreadable,
	type WorkspaceSetupFacts,
} from "@/areas/workspaces/admin/settings/workspace-setup";
import type { WorkspaceSetupSummaryState } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary";
import { reviewModelServes } from "@/components/practice-vocabulary/review-readiness";
import { supportsPracticeFeedback } from "@/lib/item-kinds";
import { combineReadFailures } from "@/lib/panel-state";
import { integrationDetail, integrationPageTitle } from "@/lib/provider/integration-details";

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

function resolveSetupSource(
	workspace: Workspace | undefined,
	catalog: readonly IntegrationCatalogEntry[] | undefined,
	firstProvider: string | undefined,
) {
	const kind =
		workspace?.kind ??
		workspace?.providerType ??
		catalog?.find((candidate) => candidate.connectionState === "ACTIVE")?.kind ??
		firstProvider ??
		catalog?.find((candidate) => integrationDetail(candidate.kind).personalSetup !== undefined)
			?.kind ??
		catalog?.[0]?.kind;
	const entry = catalog?.find((candidate) => candidate.kind === kind);
	const service = integrationDetail(kind);
	const personal = service.personalSetup !== undefined;
	return {
		source:
			kind === undefined
				? undefined
				: { kind, name: service.title ?? entry?.displayName ?? integrationPageTitle(kind) },
		connectionId: entry?.connectionState === "ACTIVE" ? entry.connectionId : undefined,
		personal,
		showFeedbackMode: !personal && service.observationsOnly !== true,
	};
}

/**
 * The facts of the setup summary, composed from the reads the admin pages already make. A read that
 * fails leaves its row unknown, never ready. For admin Overview and General: a page that members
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
	const { source, connectionId, personal, showFeedbackMode } = resolveSetupSource(
		workspace,
		catalog,
		firstProvider,
	);
	const sourceKind = source?.kind;
	// These pages poll while the first sync is waiting or running, and stop once the fact settles.
	const statusQuery = useQuery({
		...getConnectionSyncStatusOptions({
			path: { workspaceSlug, connectionId: connectionId ?? -1 },
		}),
		enabled: enabled && connectionId !== undefined,
		refetchInterval: (query) =>
			query.state.data !== undefined &&
			inFlight(repositoriesFact(catalog, sourceKind, query.state.data))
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
	const practices = fresh(practicesQuery)?.filter(({ state }) => state === "ACTIVE");
	const resultsOnly =
		practices !== undefined &&
		practices.length > 0 &&
		practices.every(({ kind }) => !supportsPracticeFeedback(kind));
	const rollup = fresh(rollupQuery);
	let feedbackMode: FeedbackModeFact = { status: "unknown" };
	if (rollup !== undefined) {
		feedbackMode = resultsOnly ? { status: "results-only" } : { status: "known", ...rollup };
	}
	const facts: WorkspaceSetupFacts = {
		repositories: personal
			? { status: "paired", reviewed: firstProvider === sourceKind }
			: repositoriesFact(catalog, sourceKind, fresh(statusQuery)),
		source,
		practiceReviews: practiceReviewsFact(workspace),
		practices:
			practices === undefined
				? { status: "unknown" }
				: { status: "known", chosen: practices.length },
		reviewModel,
		feedbackMode,
		firstReview,
	};
	if (failure !== undefined && setupUnreadable(facts)) {
		return failure;
	}
	return { status: "ready", facts };
}
