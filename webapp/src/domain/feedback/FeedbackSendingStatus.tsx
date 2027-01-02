import type { ReactElement } from "react";

import type { FeedbackModeAssignment, PracticeSettings } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { FEEDBACK_MODE_LABELS } from "@/domain/learning/practice-feedback-mode";

export interface FeedbackSendingStatusProps {
	/** Whether shared conversations are on for the workspace and for the organization. */
	sharedConversations: boolean;
	settings: Pick<PracticeSettings, "defaultFeedbackMode" | "workCopyEnabled">;
	/** The page where an admin changes it. */
	settingsLink?: ReactElement;
	/** Omit when the sentence describes the workspace default. */
	practice?: Pick<FeedbackModeAssignment, "effective" | "workCopyInEffect">;
	sendingDecided?: boolean;
}

/**
 * One sentence on how feedback leaves the workspace now, with the link that changes it where `settingsLink` gives one.
 *
 * **Use it** at the top of a page where an admin expects feedback to go out, such as Reviews.
 * **Not for** a setup problem that stops reviews: use `ReviewReadinessBanner`.
 *
 * It reads the feedback mode first, then the copy on the work, then the shared conversations. With
 * `practice`, the sentence is about one practice instead of the workspace default. It is text only, so
 * the caller puts it in a paragraph or a notice.
 */
export function FeedbackSendingStatus({
	sharedConversations,
	settings,
	settingsLink,
	practice,
	sendingDecided,
}: FeedbackSendingStatusProps) {
	return (
		<>
			{sendingSentence(sharedConversations, settings, practice, sendingDecided)}
			{settingsLink && (
				<>
					{" "}
					<InlineLink render={settingsLink}>Change how feedback is sent</InlineLink>
				</>
			)}
		</>
	);
}

function sendingSentence(
	sharedConversations: boolean,
	{ defaultFeedbackMode, workCopyEnabled }: FeedbackSendingStatusProps["settings"],
	practice: FeedbackSendingStatusProps["practice"],
	sendingDecided: boolean | undefined,
): string {
	if (sendingDecided === false) {
		return "This practice does not send feedback yet.";
	}
	const mode = practice?.effective ?? defaultFeedbackMode;
	if (mode !== "AUTOMATIC") {
		return practice
			? `This practice does not send feedback after reviews (${FEEDBACK_MODE_LABELS[mode]}).`
			: `Practices that follow the workspace do not send feedback after reviews (${FEEDBACK_MODE_LABELS[mode]}).`;
	}
	if (!(practice?.workCopyInEffect ?? workCopyEnabled)) {
		return "Feedback goes out after reviews. Copies on the work are off.";
	}
	return sharedConversations
		? "Feedback goes out after reviews, with a copy on the work where allowed."
		: "Feedback goes out after reviews, with no copy on the work, because shared conversations are off.";
}
