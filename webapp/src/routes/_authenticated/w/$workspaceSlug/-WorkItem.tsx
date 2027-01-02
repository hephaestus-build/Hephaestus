import { lazyRouteComponent, useLocation } from "@tanstack/react-router";
import { Suspense } from "react";

import { useWorkspaceAccess } from "@/app/access/use-workspace-access";
import { useConversationAnswers } from "@/app/shell/use-conversation-in-navigation";
import { ownItemReads } from "@/app/work/own-item-reads";
import { LevelLoading } from "@/components/patterns/status/LevelStates";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import {
	WorkItemContainer,
	type WorkItemContainerProps,
} from "@/modules/context/queries/item/WorkItemContainer";
import { ItemQuestion } from "@/modules/mentoring/sessions/ItemQuestion";
import { ItemReviewContainer } from "@/modules/reviews/history/checks/ItemReviewContainer";

import { PersonalFeedback } from "./-PersonalFeedback";

/** Only an admin can open the review history. */
const WorkReviewRead = lazyRouteComponent(
	async () => import("./admin/practices/reviews/-PracticeReviewDrawer"),
	"WorkReviewRead",
);

/** One item for each address that opens it, with its review, its feedback and a question about it. */
export function WorkItem(props: Omit<WorkItemContainerProps, "reads" | "review" | "question">) {
	const { workspaceSlug, itemId } = props;
	const hash = useLocation({
		select: (location) => (location.maskedLocation ?? location).hash,
	});
	const linked = { feedback: hash === "feedback", reviews: hash === "reviews" };
	const { chromeWorkspace, isAdmin, error } = useWorkspaceAccess();
	const opensReviews =
		isAdmin &&
		!error &&
		chromeWorkspace?.workspaceSlug === workspaceSlug &&
		chromeWorkspace.practicesEnabled;
	const canAsk = useConversationAnswers();
	return (
		<WorkItemContainer
			{...props}
			reads={ownItemReads}
			question={(open, page) => (
				<ItemQuestion workspaceSlug={workspaceSlug} itemId={itemId} canAsk={canAsk} {...open}>
					{page}
				</ItemQuestion>
			)}
			review={(opened, place) => {
				const review = (
					<ItemReviewContainer workspaceSlug={workspaceSlug} opened={opened} {...place} />
				);
				if (place.partOnly) {
					return review;
				}
				const { item, outcome, actions } = opened;
				return (
					<>
						{review}
						{(linked.feedback || (outcome && !outcome.reviewedPerson)) && (
							<Collapsible
								id="feedback"
								key={linked.feedback ? "feedback-linked" : "feedback"}
								defaultOpen={linked.feedback}
							>
								<CollapsibleSummary>Your feedback on this work</CollapsibleSummary>
								<CollapsibleContent>
									<PersonalFeedback workspaceSlug={workspaceSlug} itemId={itemId} />
								</CollapsibleContent>
							</Collapsible>
						)}
						{opensReviews && isAvailableReference(item.reference) && item.id === itemId && (
							<Collapsible
								id="reviews"
								key={linked.reviews ? "reviews-linked" : "reviews"}
								defaultOpen={linked.reviews}
							>
								<h2>
									<CollapsibleSummary>Review history and requests</CollapsibleSummary>
								</h2>
								<CollapsibleContent>
									<Suspense fallback={<LevelLoading label="Loading reviews…" />}>
										<WorkReviewRead
											workspaceSlug={workspaceSlug}
											itemId={itemId}
											requestReview={actions?.find(({ kind }) => kind === "REQUEST_REVIEW")}
										/>
									</Suspense>
								</CollapsibleContent>
							</Collapsible>
						)}
					</>
				);
			}}
		/>
	);
}
