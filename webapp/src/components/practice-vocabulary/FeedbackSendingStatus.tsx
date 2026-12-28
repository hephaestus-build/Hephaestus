import type { ReactElement } from "react";

import type { FeedbackModeAssignment, FeedbackSettings, PracticeSettings } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { FEEDBACK_MODE_LABELS } from "@/lib/practice-feedback-mode";

export interface FeedbackSendingStatusProps {
	deliveryStatus: FeedbackSettings["deliveryStatus"];
	settings: Pick<PracticeSettings, "defaultFeedbackMode" | "workCopyEnabled">;
	/** The page where an admin changes it. */
	settingsLink?: ReactElement;
	/** Omit when the sentence describes the workspace default. */
	practice?: Pick<FeedbackModeAssignment, "effective" | "workCopyInEffect">;
	sendingDecided?: boolean;
}

/** One line on how feedback leaves the workspace now, with the way to change it. */
export function FeedbackSendingStatus({
	deliveryStatus,
	settings,
	settingsLink,
	practice,
	sendingDecided,
}: FeedbackSendingStatusProps) {
	return (
		<>
			{sendingSentence(deliveryStatus, settings, practice, sendingDecided)}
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
	deliveryStatus: FeedbackSendingStatusProps["deliveryStatus"],
	{ defaultFeedbackMode, workCopyEnabled }: FeedbackSendingStatusProps["settings"],
	practice: FeedbackSendingStatusProps["practice"],
	sendingDecided: boolean | undefined,
): string {
	if (deliveryStatus === "PAUSED") {
		return "Feedback is stopped for this workspace. No new feedback goes out.";
	}
	if (sendingDecided === false) {
		return "This practice does not send feedback yet.";
	}
	const mode = practice?.effective ?? defaultFeedbackMode;
	if (mode !== "AUTOMATIC") {
		return practice
			? `This practice does not send feedback after reviews (${FEEDBACK_MODE_LABELS[mode]}).`
			: `Practices that follow the workspace do not send feedback after reviews (${FEEDBACK_MODE_LABELS[mode]}).`;
	}
	if (!practice) {
		return workCopyEnabled
			? "Practices that follow the workspace send feedback after reviews, with a copy on the work where allowed."
			: "Practices that follow the workspace send feedback after reviews without a copy on the work.";
	}
	return practice.workCopyInEffect
		? "This practice sends feedback after reviews, with a copy on the work where allowed."
		: "This practice sends feedback after reviews without a copy on the work.";
}
