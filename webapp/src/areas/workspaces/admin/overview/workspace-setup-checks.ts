import type { WorkspaceOverview } from "@/api/types.gen";

export function workspaceSetupPreferenceKey(reader: string | undefined, workspaceSlug: string) {
	return reader === undefined ? undefined : `workspace-setup:${reader}:${workspaceSlug}`;
}

function oneEnabled(automatic: boolean | undefined, onRequest: boolean | undefined) {
	if (automatic === true || onRequest === true) {
		return true;
	}
	return automatic === false && onRequest === false ? false : undefined;
}

export function workspaceSetupChecks(overview: WorkspaceOverview | undefined) {
	const { reviews, feedback, models } = overview ?? {};
	return {
		model: models?.reviewNeedsBudget === true ? false : models?.reviewReady,
		practices: overview?.practicesChosen,
		reviews: oneEnabled(reviews?.automatic, reviews?.onRequest),
		firstReview: overview?.firstReviewAvailable,
		feedback: oneEnabled(feedback?.automatic, feedback?.onRequest),
	};
}
