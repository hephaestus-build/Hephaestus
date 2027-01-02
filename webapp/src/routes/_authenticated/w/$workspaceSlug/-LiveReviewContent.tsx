import type { ComponentProps } from "react";

import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { ReviewAnswersContainer } from "@/areas/reviews/checks/ReviewAnswersContainer";
import { LiveReviewContainer } from "@/areas/reviews/runs/live-review/LiveReviewContainer";
import { RecentSignInConfirmAccess } from "@/routes/-settings/RecentSignInConfirmAccess";

/** The run of a review with the answers that it recorded, for each page and drawer that shows one. */
export function LiveReviewContent(
	props: Omit<ComponentProps<typeof LiveReviewContainer>, "answers" | "confirmAccess">,
) {
	const { workspaceSlug, reviewId } = props;
	const { isAdmin } = useWorkspaceAccess();
	return (
		<LiveReviewContainer
			{...props}
			answers={
				<ReviewAnswersContainer
					workspaceSlug={workspaceSlug}
					reviewId={reviewId}
					isAdmin={isAdmin}
				/>
			}
			confirmAccess={(refused) => <RecentSignInConfirmAccess {...refused} />}
		/>
	);
}
