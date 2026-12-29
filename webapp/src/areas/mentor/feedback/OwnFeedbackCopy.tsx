import { CopyOnTheWork, NoCopyOnTheWork } from "@/areas/mentor/feedback/CopyOnTheWork";
import { useOwnCopyOnTheWork } from "@/areas/mentor/hooks/use-own-copy-on-the-work";

/**
 * One open card's copy on the work, which its own read feeds. A card that shows only
 * its copy says nothing of the page keeping its feedback.
 */
export function OwnFeedbackCopy({
	workspaceSlug,
	feedbackId,
	copyOnly = false,
	practiceId,
}: {
	workspaceSlug: string;
	feedbackId: string;
	copyOnly?: boolean;
	practiceId?: string;
}) {
	const state = useOwnCopyOnTheWork(workspaceSlug, feedbackId, practiceId);
	return state === undefined ? (
		<NoCopyOnTheWork />
	) : (
		<CopyOnTheWork state={state} copyOnly={copyOnly} />
	);
}
