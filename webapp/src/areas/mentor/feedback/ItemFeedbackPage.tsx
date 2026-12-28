import type { ReactElement, ReactNode } from "react";

import type { ItemRef } from "@/api/types.gen";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";
import { itemKindLabel, itemKindNoun, itemName } from "@/lib/item-kinds";
import { hasText } from "@/lib/text";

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

/**
 * "Your feedback on pull request #16", so a reader who arrives from a comment on the work can tell
 * it is the right one. A document or conversation has no number, so it is "this document".
 */
function feedbackTitle(item: ItemRef | undefined): string {
	if (item === undefined) {
		return "Your feedback on this work";
	}
	const noun = itemKindNoun(item.kind, 1, item.provider);
	const numbered = itemName(item) !== itemKindLabel(item.kind, 1, item.provider);
	return numbered ? `Your feedback on ${noun} ${item.label}` : `Your feedback on this ${noun}`;
}

/** Links a review to the original work. Show response guidance only when there is feedback to answer. */
export function ItemFeedbackPage({
	item,
	answerable,
	reviews,
	profileLink,
}: ItemFeedbackPageProps) {
	const name = item && (hasText(item.title) ? item.title : item.label);
	return (
		<PageLayout width="focused">
			<div className="space-y-2">
				<PageHeader
					title={feedbackTitle(item)}
					description={
						item !== undefined && hasText(name) ? (
							<InlineLink href={item.url} external>
								{name}
							</InlineLink>
						) : undefined
					}
					back={
						profileLink && <PageBackLink render={profileLink}>See all your feedback</PageBackLink>
					}
				/>
				{answerable && (
					<div className="max-w-prose space-y-1 text-sm">
						<p>Only you see your answers and notes.</p>
						<DisagreementGuide />
					</div>
				)}
			</div>
			{reviews}
		</PageLayout>
	);
}
