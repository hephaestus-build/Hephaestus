import type { ReactElement } from "react";

import type { FeedbackSettings, PracticeSettings } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { FEEDBACK_MODE_LABELS } from "@/lib/practice-feedback-mode";

export interface FeedbackSendingStatusProps {
	deliveryStatus: FeedbackSettings["deliveryStatus"];
	settings: Pick<PracticeSettings, "defaultFeedbackMode" | "workCopyEnabled">;
	/** The page where an admin changes it. */
	settingsLink: ReactElement;
}

/** One line on how feedback leaves the workspace now, with the way to change it. */
export function FeedbackSendingStatus({
	deliveryStatus,
	settings,
	settingsLink,
}: FeedbackSendingStatusProps) {
	return (
		<>
			{sendingSentence(deliveryStatus, settings)}{" "}
			<InlineLink render={settingsLink}>Change how feedback is sent</InlineLink>
		</>
	);
}

function sendingSentence(
	deliveryStatus: FeedbackSendingStatusProps["deliveryStatus"],
	{ defaultFeedbackMode, workCopyEnabled }: FeedbackSendingStatusProps["settings"],
): string {
	if (deliveryStatus === "PAUSED") {
		return "Sending is paused in this workspace. No new feedback goes out.";
	}
	if (defaultFeedbackMode !== "AUTOMATIC") {
		return `The workspace’s feedback mode is ${FEEDBACK_MODE_LABELS[defaultFeedbackMode]}. Feedback goes out only for groups and practices with their own mode.`;
	}
	return workCopyEnabled
		? "Feedback goes to practice pages and conversations, with a copy on the work, unless a group or practice has its own mode."
		: "Feedback goes to practice pages and conversations, without a copy on the work, unless a group or practice has its own mode.";
}
