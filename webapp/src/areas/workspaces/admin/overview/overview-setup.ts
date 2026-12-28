import type { WorkspaceOverview } from "@/api/types.gen";
import type { WorkspaceSetupFacts } from "@/areas/workspaces/admin/settings/workspace-setup";
import { getProviderTerms, isScmProvider } from "@/lib/provider/provider-terms";

export function workspaceSetupPreferenceKey(reader: string | undefined, workspaceSlug: string) {
	return reader === undefined ? undefined : `workspace-setup:${reader}:${workspaceSlug}`;
}

function sourceStep(overview: WorkspaceOverview | undefined, facts?: WorkspaceSetupFacts) {
	const source = facts?.source;
	const status = facts?.repositories.status;
	if (source === undefined) {
		return {
			label: "Choose what Hephaestus reads",
			done: status === "not-connected" ? false : undefined,
		};
	}
	const checked = status !== undefined && status !== "unknown";
	if (isScmProvider(source.kind)) {
		return {
			label: `Connect ${getProviderTerms(source.kind).repositories.toLowerCase()}`,
			done: checked ? overview?.reviews?.sourceReady : undefined,
		};
	}
	return { label: `Connect ${source.name}`, done: checked ? status === "synced" : undefined };
}

export function overviewSetupSteps(
	overview: WorkspaceOverview | undefined,
	facts?: WorkspaceSetupFacts,
	feedbackSupported = true,
) {
	return [
		{
			...sourceStep(overview, facts),
			page: "integrations",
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
			label: feedbackSupported ? "Choose how to send feedback" : "Check how reviews return results",
			page: "review-settings",
			done:
				overview?.feedback &&
				(!feedbackSupported ||
					overview.feedback.automatic === true ||
					overview.feedback.onRequest === true),
		},
	] as const;
}
