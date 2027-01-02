import { Link } from "@tanstack/react-router";
import { useOwnItemFeedback } from "@/modules/mentoring/conversations/feedback/use-own-item-feedback";

import { useWorkspaceFeatures } from "@/app/access/use-workspace-features";
import { ItemFeedback } from "@/modules/mentoring/conversations/feedback/ItemFeedback";
import { useFeedbackResponseWrite } from "@/modules/mentoring/conversations/feedback/use-feedback-response-write";
import { OPENS_FEEDBACK } from "@/modules/platform/navigation/shared/open-confirmation";

/** The reader's own feedback on one piece of work, below the work. */
export function PersonalFeedback({
	workspaceSlug,
	itemId,
}: {
	workspaceSlug: string;
	itemId: string;
}) {
	const read = useOwnItemFeedback(workspaceSlug, itemId);
	const responses = useFeedbackResponseWrite(workspaceSlug);
	const { practicesEnabled } = useWorkspaceFeatures(workspaceSlug);
	return (
		<ItemFeedback
			state={read.status === "ready" ? { status: "ready", feedback: read.data } : read}
			responses={responses}
			reviewLink={(reviewId) => (
				<Link to="/w/$workspaceSlug/reviews/$reviewId" params={{ workspaceSlug, reviewId }} />
			)}
			allFeedbackLink={
				practicesEnabled === true ? (
					<Link
						to="/w/$workspaceSlug/feedback"
						params={{ workspaceSlug }}
						data-agent-confirm={OPENS_FEEDBACK}
					/>
				) : undefined
			}
		/>
	);
}
