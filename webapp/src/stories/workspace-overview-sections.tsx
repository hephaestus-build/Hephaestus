import { WorkspaceBudgetSnapshot } from "@/areas/ai-models/admin/usage/WorkspaceBudgetSnapshot";
import { AtCurrentPace } from "@/areas/ai-models/admin/usage/WorkspaceBudgetSnapshot.stories";
import { WorkspaceConnectionSnapshot } from "@/areas/connections/admin/integrations/WorkspaceConnectionSnapshot";
import { Synced } from "@/areas/connections/admin/integrations/WorkspaceConnectionSnapshot.stories";
import { Busy } from "@/areas/reviews/admin/practice-reviews/ReviewQueueNow.stories";
import { WorkspaceReviewActivity } from "@/areas/reviews/admin/practice-reviews/WorkspaceReviewActivity";
import { SelectDate } from "@/areas/reviews/admin/practice-reviews/WorkspaceReviewActivity.stories";
import { WorkspaceSetupSummary } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary";
import { CompletedOverview } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary.stories";

/** Compose the route's slots from the same props as their individual stories. */
export function workspaceOverviewSections(workspaceSlug: string) {
	return {
		setupComplete: true,
		setupDetails: (
			<WorkspaceSetupSummary {...CompletedOverview.composed.args} workspaceSlug={workspaceSlug} />
		),
		reviewActivity: (
			<WorkspaceReviewActivity
				{...SelectDate.composed.args}
				workspaceSlug={workspaceSlug}
				provider="GITHUB"
				queue={Busy.composed.args.state}
			/>
		),
		integrationStatus: (
			<WorkspaceConnectionSnapshot {...Synced.composed.args} workspaceSlug={workspaceSlug} />
		),
		budgetStatus: (
			<WorkspaceBudgetSnapshot {...AtCurrentPace.composed.args} workspaceSlug={workspaceSlug} />
		),
	};
}
