import type { ReactNode } from "react";

import {
	MessageAttribution,
	MessageText,
} from "@/components/patterns/conversation/MessageAttribution";
import { Message, MessageAvatar, MessageContent } from "@/components/ui/message";
import { rendersContent } from "@/lib/react-node";

import {
	memberName,
	type TeamMemberMessageData,
	type TeamQuestionAnswerState,
} from "./team-place-entries";

const ANSWER_STATE_TEXT: Readonly<Record<TeamQuestionAnswerState, string>> = {
	WAITING: "Hephaestus has not answered yet. Its answer appears in this discussion.",
	NOT_ANSWERED: "Hephaestus did not answer this question.",
};

export interface TeamMemberMessageProps {
	message: TeamMemberMessageData;
	/** A permitted action on this message, such as taking back a question. */
	action?: ReactNode;
}

/** A deleted message keeps its place in the discussion without identifying the author. */
export function TeamMemberMessage({ message, action }: TeamMemberMessageProps) {
	if (message.deleted) {
		return (
			<Message>
				<MessageAvatar aria-hidden />
				<MessageContent>
					<p className="text-sm text-muted-foreground italic">This message was removed</p>
				</MessageContent>
			</Message>
		);
	}
	const { author, answerState } = message;
	return (
		<Message>
			<MessageAttribution
				createdAt={message.createdAt}
				speaker={{ kind: "member", name: memberName(author), avatarUrl: author.avatarUrl }}
			/>
			<MessageContent>
				<MessageText>{message.text}</MessageText>
				{(answerState !== undefined || rendersContent(action)) && (
					<div className="flex flex-col gap-1">
						{answerState !== undefined && (
							<p className="text-sm text-muted-foreground">{ANSWER_STATE_TEXT[answerState]}</p>
						)}
						{action}
					</div>
				)}
			</MessageContent>
		</Message>
	);
}
