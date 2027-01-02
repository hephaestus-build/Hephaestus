import { MessageSquareTextIcon } from "lucide-react";
import type { ReactElement } from "react";

import type { OwnItemFeedback } from "@/api/types.gen";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

import { OwnFeedbackList, type OwnFeedbackListProps } from "./OwnFeedbackList";

export interface ItemFeedbackProps extends Required<Pick<OwnFeedbackListProps, "responses">> {
	/** The feedback that reached the reader about this work, newest first. */
	state: PanelState<{ feedback: readonly OwnItemFeedback[] }>;
	reviewLink: (reviewId: string) => ReactElement;
	/** The way to every piece of feedback. Absent while the workspace does not review work. */
	allFeedbackLink?: ReactElement;
}

function DisagreementGuide() {
	return (
		<Collapsible>
			<CollapsibleSummary>What happens if I disagree?</CollapsibleSummary>
			<CollapsibleContent>
				<ul className="max-w-prose list-disc space-y-2 ps-4 text-muted-foreground">
					<li>
						Your feedback card closes. Taking back your disagreement reopens the card unless
						something else closed it.
					</li>
					<li>
						Everyone who can open this work can see your name, that you disagreed, and your reason.
						A workspace admin decides about it. Until then, you can take it back.
					</li>
					<li>
						Hephaestus does not repeat a point that it already told you, unless the point changes or
						comes back.
					</li>
				</ul>
			</CollapsibleContent>
		</Collapsible>
	);
}

/**
 * The page that a comment on the work links to. Anyone who can see the comment can follow the link,
 * so a reader without feedback is told whose feedback stands here, and not how to answer it.
 */
export function ItemFeedback({ state, responses, reviewLink, allFeedbackLink }: ItemFeedbackProps) {
	return (
		<div className="space-y-3">
			{allFeedbackLink && (
				<InlineLink
					className="inline-flex min-h-11 items-center"
					render={allFeedbackLink}
					tone="prose"
				>
					See all your feedback
				</InlineLink>
			)}
			<FeedbackOnItem state={state} responses={responses} reviewLink={reviewLink} />
		</div>
	);
}

function FeedbackOnItem({
	state,
	responses,
	reviewLink,
}: Omit<ItemFeedbackProps, "allFeedbackLink">) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading your feedback on this work">
				<div className="flex flex-col gap-3">
					<Skeleton className="h-6 w-56 max-w-full" />
					<Skeleton className="h-11 w-80 max-w-full" />
				</div>
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				{...state}
				title="We could not load your feedback on this work"
				retrySubject="your feedback on this work"
				className="max-w-xl"
			/>
		);
	}
	const { feedback } = state;
	if (feedback.length === 0) {
		return (
			<EmptyState
				variant="plain"
				icon={<MessageSquareTextIcon />}
				title="You have no feedback on this work"
				description="Only the person whom feedback is for sees it here, while they can open the work."
			/>
		);
	}
	const reviewOf = new Map(feedback.map((each) => [each.feedback.id, each.reviewId]));
	return (
		<>
			<div className="max-w-prose text-sm">
				<DisagreementGuide />
			</div>
			<OwnFeedbackList
				feedback={feedback.map((each) => each.feedback)}
				responses={responses}
				reviewLink={(id) => reviewLink(reviewOf.get(id) ?? "")}
			/>
		</>
	);
}
