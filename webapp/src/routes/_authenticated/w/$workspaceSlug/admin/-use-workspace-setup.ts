import { useQuery, type UseQueryResult } from "@tanstack/react-query";

import {
	getFeedbackModeRollupOptions,
	listPracticesOptions,
	listReviewsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { ListModelAssignmentsResponse, Workspace } from "@/api/types.gen";
import { useSourceSetup } from "@/areas/context/connections/hooks/use-source-setup";
import { feedbackModeSetupRow } from "@/domain/feedback/feedback-mode-setup";
import { reviewModelServes } from "@/domain/reviews/review-readiness";
import { combineReadFailures, confirmedData } from "@/lib/panel-state";
import {
	type FirstReviewFact,
	type PracticeReviewsFact,
	type ReviewModelFact,
	setupUnreadable,
	type WorkspaceSetupFacts,
} from "@/modules/organizations/workspaces/setup/workspace-setup";
import type { WorkspaceSetupSummaryState } from "@/modules/organizations/workspaces/setup/WorkspaceSetupSummary";
import { workspaceDetailsOptions } from "@/modules/organizations/workspaces/workspace-cache";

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
	const path = { workspaceSlug };
	const workspaceQuery = useQuery({ ...workspaceDetailsOptions(path.workspaceSlug), enabled });
	const sources = useSourceSetup(workspaceSlug, { enabled });
	const practicesQuery = useQuery({ ...listPracticesOptions({ path }), enabled });
	const rollupQuery = useQuery({ ...getFeedbackModeRollupOptions({ path }), enabled });
	const finishedReviewsQuery = useQuery({
		...listReviewsOptions({
			path,
			query: { size: 1, kind: "ITEM", status: ["COMPLETE", "PARTIAL"] },
		}),
		enabled,
	});

	const queries: UseQueryResult<unknown, unknown>[] = [
		workspaceQuery,
		...sources.reads,
		practicesQuery,
		bindingsQuery,
		rollupQuery,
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
	const practices = confirmedData(practicesQuery);
	const facts: WorkspaceSetupFacts = {
		sources: sources.rows,
		practiceReviews: practiceReviewsFact(confirmedData(workspaceQuery)),
		practices:
			practices === undefined
				? { status: "unknown" }
				: { status: "known", count: practices.length },
		reviewModel,
		feedbackMode: feedbackModeSetupRow(confirmedData(rollupQuery)),
		firstReview,
	};
	if (failure !== undefined && setupUnreadable(facts)) {
		return failure;
	}
	return { status: "ready", facts };
}
