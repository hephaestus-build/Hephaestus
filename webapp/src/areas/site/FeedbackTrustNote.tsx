import { DocLink } from "@/components/common/DocLink";

import { FEEDBACK_TRUST } from "./feedback-trust";

/**
 * `FEEDBACK_TRUST` with a link to the privacy page for access and exports. The landing and About
 * heroes and the sign-in card show it. The sign-in window shows the words alone (`feedback-trust.ts`).
 */
export function FeedbackTrustNote({ className }: { className?: string }) {
	return (
		<p className={className}>
			{FEEDBACK_TRUST} <DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
		</p>
	);
}
