import { useActiveWorkspaceSlug } from "@/app/access/use-active-workspace";
import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { useWorkspaceFeatures } from "@/app/access/use-workspace-features";
import type { FeedbackTab } from "@/domain/feedback/feedback-card-model";
import { firstReviewLinks } from "@/domain/items/first-review-links";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { feedbackCardEntries } from "@/modules/mentoring/conversations/feedback/feedback-card-entries";
import type { FeedbackPageProps } from "@/modules/mentoring/conversations/feedback/FeedbackPage";
import { OwnCopyContainer } from "@/modules/mentoring/conversations/feedback/OwnCopyContainer";
import { usePracticePageFeedback } from "@/modules/mentoring/conversations/feedback/use-practice-page-feedback";
import { useOwnReviewReadiness } from "@/modules/reviews/history/use-own-review-readiness";

export interface OwnFeedbackRequest {
	workspaceSlug: string;
	/** The address of the page, where a reader comes back to after a settings page. */
	returnTo: string;
	tab: FeedbackTab;
	onTabChange: (tab: FeedbackTab) => void;
	/** Opens the practice that a card names. */
	onOpenPractice: (practiceSlug: string) => void;
}

/** The reader's feedback cards and what starts a review, for each page that lists the cards. */
export function useOwnFeedback({
	workspaceSlug,
	returnTo,
	tab,
	onTabChange,
	onOpenPractice,
}: OwnFeedbackRequest): FeedbackPageProps {
	// From the reader's own membership: an admin read here would ask an admin for a passkey step-up.
	const { isAdmin, hidden } = useWorkspaceAccess();
	const workspace = useActiveWorkspaceSlug().workspaces.find(
		(each) => each.workspaceSlug === workspaceSlug,
	);
	const features = useWorkspaceFeatures(workspaceSlug);
	// The read marks the cards as seen, so it waits until this workspace is known to review work.
	const feedback = usePracticePageFeedback({
		workspaceSlug,
		enabled: features.practicesEnabled === true,
	});
	const readiness = useOwnReviewReadiness(workspaceSlug);
	// A hidden member gets this reason too, so its text waits for the reader's own membership.
	const showsReadiness =
		readiness !== undefined && !(readiness.blocker === "NOT_ELIGIBLE" && hidden === undefined);
	return {
		readiness: showsReadiness
			? {
					workspaceName: workspace?.displayName ?? workspaceSlug,
					readiness,
					hidden,
					...firstReviewLinks({ workspaceSlug, isAdmin, returnTo }),
				}
			: undefined,
		feedback: {
			tab,
			onTabChange,
			cards: feedbackCardEntries([...feedback.cards, ...feedback.copyOnlyCards], {
				ratingProps: feedback.ratingProps,
				removalProps: feedback.removalProps,
				renderCopy: (feedbackId, copyOnly = false) => (
					<OwnCopyContainer
						workspaceSlug={workspaceSlug}
						feedbackId={feedbackId}
						copyOnly={copyOnly}
					/>
				),
				onOpenPractice,
			}),
			state: combinePanelStates([
				queryLoadState({ ...features, isPending: features.isLoading }),
				feedback.state,
			]),
		},
	};
}
