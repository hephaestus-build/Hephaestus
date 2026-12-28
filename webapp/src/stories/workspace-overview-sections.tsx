import { WorkspaceNow } from "@/areas/reviews/admin/practice-reviews/WorkspaceNow";
import { InProgress } from "@/areas/reviews/admin/practice-reviews/WorkspaceNow.stories";
import { WorkspaceReviewActivity } from "@/areas/reviews/admin/practice-reviews/WorkspaceReviewActivity";
import { SelectDate } from "@/areas/reviews/admin/practice-reviews/WorkspaceReviewActivity.stories";
import { WorkspaceSetupSummary } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary";
import { CompletedOverview } from "@/areas/workspaces/admin/settings/WorkspaceSetupSummary.stories";
import { Stateful } from "@/stories/stateful";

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
				mentoring={InProgress.composed.args.mentoring}
			/>
		),
		now: (
			<Stateful<string | undefined> initial={undefined}>
				{(selected, onSelect) => (
					<WorkspaceNow
						{...InProgress.composed.args}
						selected={selected}
						onSelect={onSelect}
						workspaceSlug={workspaceSlug}
					/>
				)}
			</Stateful>
		),
	};
}
