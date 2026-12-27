import type { ReactElement, ReactNode } from "react";
import { Message, MessageContent } from "@/components/ui/message";

import {
	MessageAttribution,
	MessageText,
} from "@/components/patterns/conversation/MessageAttribution";

import type { TeamAnchor, TeamMentorMessageData } from "./team-place-entries";
import { TeamAnswerUse } from "./TeamAnswerUse";
import { TeamCitations } from "./TeamCitations";

/** The one fixed line for a message Hephaestus did not write. Its cause stays on the record and is never shown. */
const NOT_COMPOSED: Readonly<Record<TeamMentorMessageData["kind"], string>> = {
	REVIEW_FEEDBACK: "Hephaestus is not mentoring this review.",
	ANSWER: "Hephaestus cannot answer here.",
};

/** Also for a message whose choice is about a problem that was deleted: the server redacts it the same way. */
const STALE = "This message is hidden because something it rests on is no longer available.";

export interface TeamMentorMessageProps {
	message: TeamMentorMessageData;
	subject: string;
	/** Opens a cited anchor in its reviewed version. */
	anchorLink?: (anchor: TeamAnchor) => ReactElement;
	/** Shown under the citations, such as the options Hephaestus proposes. */
	children?: ReactNode;
}

/**
 * Hephaestus in a team place thread: the feedback posted when a review sealed, or an answer to a member's question.
 * A written message shows its words, the places in the work it cites, and What Hephaestus used. A message Hephaestus
 * did not write, or one the server hid because something it rests on is gone (a cited source, or the problem of its
 * choice), shows one fixed line and no old words.
 */
export function TeamMentorMessage({
	message,
	subject,
	anchorLink,
	children,
}: TeamMentorMessageProps) {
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
						{children}
						{/* Last, so the message's own evidence and options read before the list of what it used. */}
						<TeamAnswerUse used={message.answerUse} subject={subject} />
					</>
				) : (
					<p className="text-sm text-muted-foreground italic">
						{message.status === "STALE" ? STALE : NOT_COMPOSED[message.kind]}
					</p>
				)}
			</MessageContent>
		</Message>
	);
}
