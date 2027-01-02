import { useQuery, type UseQueryResult } from "@tanstack/react-query";

import type { ListModelAssignmentsResponse, Workspace } from "@/api/types.gen";
import { combineReadFailures, confirmedData } from "@/lib/panel-state";
import { useSourceSetup } from "@/modules/context/queries/setup/use-source-setup";
import {
	type FirstReviewFact,
	type PracticeReviewsFact,
	type ReviewModelFact,
	setupUnreadable,
	type WorkspaceSetupFacts,
} from "@/modules/organizations/workspaces/setup/workspace-setup";
import type { WorkspaceSetupSummaryState } from "@/modules/organizations/workspaces/setup/WorkspaceSetupSummary";
import { workspaceDetailsOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { finishedItemReviews } from "@/modules/reviews/history/review-history-cache";
import { reviewModelServes } from "@/modules/reviews/triggers/review-readiness";

/** A read that is in, or failed: either way its row can say something. A read never enabled is pending. */
function settled(query: UseQueryResult<unknown, unknown>): boolean {
	return query.isSuccess || query.isError;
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
 * fails leaves its row unknown, never ready. For the admin Settings page only: a page that members
 * also open must not make admin reads, since one refused for a missing passkey confirmation sends
 * the reader away to confirm it.
 */
export function useWorkspaceSetup(
	workspaceSlug: string,
	bindingsQuery: UseQueryResult<ListModelAssignmentsResponse, unknown>,
	{ enabled = true }: { enabled?: boolean } = {},
): WorkspaceSetupSummaryState {
	const workspaceQuery = useQuery({ ...workspaceDetailsOptions(workspaceSlug), enabled });
	const sources = useSourceSetup(workspaceSlug, { enabled });
	const finishedReviewsQuery = useQuery({
		...finishedItemReviews(workspaceSlug),
		enabled,
	});

	const queries: UseQueryResult<unknown, unknown>[] = [
		workspaceQuery,
		...sources.reads,
		bindingsQuery,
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

	const bindings = confirmedData(bindingsQuery);
	const reviewModel: ReviewModelFact =
		bindings === undefined
			? { status: "unknown" }
			: { status: "known", serves: reviewModelServes(bindings) };
	const finished = confirmedData(finishedReviewsQuery)?.totalElements;
	let firstReview: FirstReviewFact = { status: "unknown" };
	if (finished !== undefined) {
		firstReview = finished > 0 ? { status: "done" } : { status: "none" };
	}
	const facts: WorkspaceSetupFacts = {
		sources: sources.rows,
		practiceReviews: practiceReviewsFact(confirmedData(workspaceQuery)),
		reviewModel,
		firstReview,
	};
	if (failure !== undefined && setupUnreadable(facts)) {
		return failure;
	}
	return { status: "ready", facts };
}
