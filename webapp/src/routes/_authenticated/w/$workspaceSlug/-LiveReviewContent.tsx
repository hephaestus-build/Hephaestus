import { Link } from "@tanstack/react-router";
import type { ComponentProps } from "react";

import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { RunDetailContainer } from "@/app/reviews/RunDetailContainer";
import { useLiveReview } from "@/app/reviews/use-live-review";
import { useRunTraces } from "@/app/reviews/use-run-traces";
import { ReviewAnswersContainer } from "@/areas/reviews/checks/ReviewAnswersContainer";
import { feedbackSentences } from "@/areas/reviews/runs/feedback-after-review";
import { CommentsOnWorkContainer } from "@/areas/reviews/runs/live-review/CommentsOnWorkContainer";
import type { LiveReviewAddress } from "@/areas/reviews/runs/live-review/live-review";
import { LiveReviewContainer } from "@/areas/reviews/runs/live-review/LiveReviewContainer";
import { detailSearch } from "@/components/patterns/details/drawer/detail-stack";
import { practiceLevel } from "@/domain/navigation/practice-profile-address";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";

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
						confirmAccess={(refused) => <RecentSignInContainer {...refused} />}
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
