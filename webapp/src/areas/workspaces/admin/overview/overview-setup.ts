import type { WorkspaceOverview } from "@/api/types.gen";
import type { WorkspaceSetupFacts } from "@/areas/workspaces/admin/settings/workspace-setup";
import { getProviderTerms, isScmProvider } from "@/lib/provider/provider-terms";

import { workspaceSetupChecks } from "./workspace-setup-checks";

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
	if (facts?.repositories.status === "paired") {
		return { label: `Review work from the ${source.name}`, done: facts.repositories.reviewed };
	}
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
	const checks = workspaceSetupChecks(overview);
	return [
		{
			...sourceStep(overview, facts),
			page: "integrations",
		},
		{
			label: "Choose a model and budget",
			page: "workspace-ai-models",
			done: checks.model,
		},
		{ label: "Choose practices", page: "practice-setup", done: checks.practices },
		{ label: "Turn on reviews", page: "review-settings", done: checks.reviews },
		{ label: "Look at a first review", page: "practice-reviews", done: checks.firstReview },
		{
			label: feedbackSupported ? "Choose how to send feedback" : "Check how reviews return results",
			page: "review-settings",
			done: feedbackSupported ? checks.feedback : overview?.feedback && true,
		},
	] as const;
}
