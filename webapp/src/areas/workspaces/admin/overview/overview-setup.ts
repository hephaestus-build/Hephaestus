import type { WorkspaceOverview } from "@/api/types.gen";

export function workspaceSetupPreferenceKey(reader: string | undefined, workspaceSlug: string) {
	return reader === undefined ? undefined : `workspace-setup:${reader}:${workspaceSlug}`;
}

export function overviewSetupSteps(overview: WorkspaceOverview | undefined) {
	return [
		{
			label: "Choose what Hephaestus reads",
			page: "integrations",
			done: overview?.reviews?.sourceReady,
		},
		{
			label: "Choose a model and budget",
			page: "workspace-ai-models",
			done:
				overview?.models &&
				overview.models.reviewReady === true &&
				overview.models.reviewNeedsBudget !== true,
		},
		{ label: "Choose practices", page: "practice-setup", done: overview?.practicesChosen },
		{
			label: "Turn on reviews",
			page: "review-settings",
			done:
				overview?.reviews &&
				(overview.reviews.automatic === true || overview.reviews.onRequest === true),
		},
		{
			label: "Look at a first review",
			page: "practice-reviews",
			done: overview?.firstReviewAvailable,
		},
		{
			label: "Choose how to send feedback",
			page: "review-settings",
			done:
				overview?.feedback &&
				(overview.feedback.automatic === true || overview.feedback.onRequest === true),
		},
	] as const;
}
