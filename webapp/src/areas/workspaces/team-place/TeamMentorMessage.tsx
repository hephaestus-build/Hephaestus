import type { ReactElement } from "react";

import { Message, MessageContent } from "@/components/ui/message";

import {
	MessageAttribution,
	MessageText,
} from "@/components/patterns/conversation/MessageAttribution";

import type { TeamAnchor, TeamMentorMessageData } from "./team-place-entries";
import { TeamAnswerUse } from "./TeamAnswerUse";
import { TeamCitations } from "./TeamCitations";

/** The one fixed line for a message Hephaestus did not write. Its cause stays on the record and is never shown. */
const NOT_COMPOSED = "Hephaestus is not mentoring this review.";

const STALE = "This message is hidden because something it rests on is no longer available.";

export interface TeamMentorMessageProps {
	message: TeamMentorMessageData;
	subject: string;
	/** Opens a cited anchor in its reviewed version. */
	anchorLink?: (anchor: TeamAnchor) => ReactElement;
}

/**
 * Hephaestus in a team place thread: the feedback posted when a review sealed.
 * A written message shows its words, the places in the work it cites, and What Hephaestus used. A message Hephaestus
 * did not write, or one the server hid because something it rests on is gone, shows one fixed line and no old words.
 */
export function TeamMentorMessage({ message, subject, anchorLink }: TeamMentorMessageProps) {
	const composed = message.status === "COMPOSED";
	return (
		<Message>
			<MessageAttribution
				speaker={{ kind: "hephaestus", ai: composed }}
				createdAt={message.createdAt}
			/>
			<MessageContent>
				{composed ? (
					<>
						<MessageText>{message.body ?? ""}</MessageText>
						<TeamCitations citations={message.citations} anchorLink={anchorLink} />
						<TeamAnswerUse used={message.answerUse} subject={subject} />
					</>
				) : (
					<p className="text-sm text-muted-foreground italic">
						{message.status === "STALE" ? STALE : NOT_COMPOSED}
					</p>
				)}
			</MessageContent>
		</Message>
	);
}
