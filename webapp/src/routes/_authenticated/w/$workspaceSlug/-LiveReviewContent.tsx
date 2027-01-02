import { Link } from "@tanstack/react-router";
import type { ComponentProps } from "react";

import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { ReviewAnswersContainer } from "@/areas/reviews/checks/ReviewAnswersContainer";
import { CommentsOnWorkContainer } from "@/areas/reviews/runs/live-review/CommentsOnWorkContainer";
import { LiveReviewContainer } from "@/areas/reviews/runs/live-review/LiveReviewContainer";
import { RunDetailContainer } from "@/areas/reviews/runs/live-review/RunDetailContainer";
import {
	useLiveReview,
	type LiveReviewAddress,
} from "@/areas/reviews/runs/live-review/use-live-review";
import { useRunTraces } from "@/areas/reviews/runs/live-review/use-run-traces";
import { feedbackSentences } from "@/areas/reviews/vocabulary/withholding-defs";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { practiceLevel } from "@/domain/navigation/practice-profile-address";
import { RecentSignInConfirmAccess } from "@/routes/-settings/RecentSignInConfirmAccess";

/**
 * The run of a review for each page and drawer that shows one: the review, the traces of its runs, the
 * comments on the work and the recorded answers, each from the part that owns it.
 */
export function LiveReviewContent({
	fallback,
	place,
	onPlaceChange,
	...address
}: LiveReviewAddress &
	Pick<ComponentProps<typeof LiveReviewContainer>, "fallback" | "place" | "onPlaceChange">) {
	const { workspaceSlug, reviewId, own } = address;
	const { isAdmin } = useWorkspaceAccess();
	const live = useLiveReview(address);
	const traces = useRunTraces(address, live);
	const itemId = live.review?.item.id;
	return (
		<LiveReviewContainer
			{...address}
			live={live}
			traces={traces}
			feedback={feedbackSentences(live.feedbackAfterReview, own)}
			comments={({ work, checks }) =>
				itemId !== undefined && (
					<CommentsOnWorkContainer
						workspaceSlug={workspaceSlug}
						itemId={itemId}
						work={work}
						checks={checks}
						confirmAccess={(refused) => <RecentSignInConfirmAccess {...refused} />}
					/>
				)
			}
			detail={(open) => <RunDetailContainer {...address} {...open} traces={traces} />}
			answers={
				<ReviewAnswersContainer
					workspaceSlug={workspaceSlug}
					reviewId={reviewId}
					isAdmin={isAdmin}
					practiceLink={(slug) => (
						<Link
							to="/w/$workspaceSlug/practices"
							params={{ workspaceSlug }}
							search={detailSearch(practiceLevel(slug))}
						/>
					)}
				/>
			}
			fallback={fallback}
			place={place}
			onPlaceChange={onPlaceChange}
		/>
	);
}
