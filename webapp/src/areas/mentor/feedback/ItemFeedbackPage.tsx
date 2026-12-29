import type { ReactElement, ReactNode } from "react";
import { isVisibleReference } from "@/lib/item-reference";

import type { ItemRef } from "@/api/types.gen";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { ItemReference, isNumbered } from "@/integrations/items/ItemReference";
import { refText } from "@/integrations/items/sentence";

export interface ItemFeedbackPageProps {
	/** The work the feedback is on: absent while its reviews load, or when none can be read. */
	item?: ItemRef;
	/**
	 * Whether the page says how to answer the feedback: only where the reader may respond and the
	 * reviews hold feedback to answer.
	 */
	answerable: boolean;
	/**
	 * The reviews of the work, with the reader's feedback and its response controls, as the route
	 * draws them. They carry their own loading, empty and error states.
	 */
	reviews: ReactNode;
	/**
	 * The way to all of the reader's feedback, for a reader who arrives from a comment on the work;
	 * absent where the workspace has no Practice profile.
	 */
	profileLink?: ReactElement;
}

/** What the reviews say when the reader has no feedback on the work. */
export const NO_ITEM_FEEDBACK = {
	title: "You have no feedback on this work",
	description:
		"Only the author can respond to feedback here. Hephaestus hides observations when it cannot verify access to their sources.",
};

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
						While you disagree, later reviews of this work omit that point from private feedback. If
						you disagree with a comment, future comments also omit that point.
					</li>
					<li>In conversation, Hephaestus leaves that point out unless you ask about it.</li>
				</ul>
			</CollapsibleContent>
		</Collapsible>
	);
}

function feedbackTitle(item: ItemRef | undefined) {
	const to = item?.reference;
	if (!to || !isVisibleReference(to)) {
		return "Your feedback on this work";
	}
	return isNumbered(to)
		? `Your feedback on ${to.noun.one} ${refText(to, "number")}`
		: `Your feedback on this ${to.noun.one}`;
}

/** Links a review to the original work. Show response guidance only when there is feedback to answer. */
export function ItemFeedbackPage({
	item,
	answerable,
	reviews,
	profileLink,
}: ItemFeedbackPageProps) {
	return (
		<PageLayout width="focused">
			<div className="space-y-2">
				<PageHeader
					title={feedbackTitle(item)}
					description={item && <ItemReference to={item.reference} level="rich" />}
					back={
						profileLink && <PageBackLink render={profileLink}>See all your feedback</PageBackLink>
					}
				/>
				{answerable && (
					<div className="max-w-prose text-sm">
						<DisagreementGuide />
					</div>
				)}
			</div>
			{reviews}
		</PageLayout>
	);
}
