import { DocLink } from "@/components/patterns/details/DocLink";

import { FEEDBACK_TRUST } from "./feedback-trust";

/**
 * The sign-in page links to the privacy guide. The sign-in dialog shows the same text without the link.
 */
export function FeedbackTrustNote({ className }: { className?: string }) {
	return (
		<p className={className}>
			{FEEDBACK_TRUST} <DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
		</p>
	);
}
