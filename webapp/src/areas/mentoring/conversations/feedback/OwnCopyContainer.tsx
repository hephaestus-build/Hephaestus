import { CopyOnTheWork, NoCopyOnTheWork } from "./CopyOnTheWork";
import { useOwnCopyOnTheWork } from "./use-own-copy-on-the-work";

/**
 * One open card's copy on the work, which its own read feeds. A card that shows only
 * its copy says nothing of the page keeping its feedback.
 */
export function OwnCopyContainer({
	workspaceSlug,
	feedbackId,
	copyOnly,
}: {
	workspaceSlug: string;
	feedbackId: string;
	copyOnly: boolean;
}) {
	const state = useOwnCopyOnTheWork(workspaceSlug, feedbackId);
	return state === undefined ? (
		<NoCopyOnTheWork />
	) : (
		<CopyOnTheWork state={state} copyOnly={copyOnly} />
	);
}
