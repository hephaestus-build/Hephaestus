import type { ReactNode, ReactElement } from "react";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { InlineLink } from "@/components/ui/inline-link";

interface ItemFeedbackProps {
	answerable: boolean;
	reviews: ReactNode;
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

export function ItemFeedback({ answerable, reviews, profileLink }: ItemFeedbackProps) {
	return (
		<div className="space-y-3">
			{profileLink && (
				<InlineLink className="inline-flex min-h-11 items-center" render={profileLink} tone="prose">
					See all your feedback
				</InlineLink>
			)}
			{answerable && (
				<div className="max-w-prose text-sm">
					<DisagreementGuide />
				</div>
			)}
			{reviews}
		</div>
	);
}
