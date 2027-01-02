import { Link } from "@tanstack/react-router";
import type { ComponentProps, ReactElement } from "react";

import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { RunDetailContainer } from "@/app/reviews/RunDetailContainer";
import { useLiveReview } from "@/app/reviews/use-live-review";
import { useRunTraces } from "@/app/reviews/use-run-traces";
import { panelState } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { CommentsOnWorkContainer } from "@/modules/mentoring/conversations/feedback/delivery/CommentsOnWorkContainer";
import { ReviewAnswersContainer } from "@/modules/reviews/history/answers/ReviewAnswersContainer";
import { LiveReviewContainer } from "@/modules/reviews/runs/LiveReviewContainer";
import { OwnReviewSummary } from "@/modules/reviews/runs/OwnReviewSummary";
import { feedbackSentences } from "@/modules/reviews/runs/shared/feedback-after-review";
import type { LiveReviewAddress } from "@/modules/reviews/runs/shared/live-review";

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
	Pick<ComponentProps<typeof LiveReviewContainer>, "place" | "onPlaceChange"> & {
		/** Shown for a review without a run that the reader may see. Without it, the state of their own review. */
		fallback?: ReactElement;
	}) {
	const { workspaceSlug, reviewId, own } = address;
	const { isAdmin } = useWorkspaceAccess();
	const live = useLiveReview(address);
	const traces = useRunTraces(address, live);
	const itemId = live.review?.item.id;
	// Somebody else's review, whose answers the reader can still see.
	const notOwn = problemStatusOf(live.personal.error) === 404;
	const summary = (
		// A review without workflow runs is a reading column, also on a wide page.
		<div className="max-w-3xl">
			<OwnReviewSummary
				state={panelState(live.personal, ({ review }) => ({ status: "ready", review }))}
			/>
		</div>
	);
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
					fallback={fallback === undefined && notOwn ? summary : undefined}
					workspaceSlug={workspaceSlug}
					reviewId={reviewId}
					isAdmin={isAdmin}
					practiceLink={(slug) => (
						<Link
							to="/w/$workspaceSlug/learning/resources/$key"
							params={{ workspaceSlug, key: slug }}
						/>
					)}
				/>
			}
			fallback={fallback ?? (notOwn ? null : summary)}
			place={place}
			onPlaceChange={onPlaceChange}
		/>
	);
}
