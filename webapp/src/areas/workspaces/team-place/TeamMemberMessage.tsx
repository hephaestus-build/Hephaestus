import type { ReactNode } from "react";

import { ConversationMessage } from "@/areas/mentor/conversation/ConversationMessage";
import { Message, MessageContent } from "@/components/ui/message";

import { memberName, type TeamMemberMessageData } from "./team-place-entries";

export interface TeamMemberMessageProps {
	message: TeamMemberMessageData;
	/** Shown under the words, such as where Hephaestus's answer to this question stands. */
	children?: ReactNode;
}

/**
 * A member's message in a team place thread, under that member's own name and avatar. A member who left keeps their
 * name. It renders through the personal conversation's message, so both kinds of conversation share one layout. A
 * deleted message keeps its place as one fixed line, with no name and no avatar.
 */
export function TeamMemberMessage({ message, children }: TeamMemberMessageProps) {
	if (message.deleted) {
		return (
			<Message className="gap-3">
				{/* The width of an avatar, so the line sits where the words of the other messages do. */}
				<div aria-hidden className="w-8 shrink-0" />
				<MessageContent>
					<p className="text-sm text-muted-foreground italic">This message was removed</p>
				</MessageContent>
			</Message>
		);
	}
	const { author } = message;
	return (
		<ConversationMessage
			message={{
				kind: "USER",
				surface: "APP",
				text: message.text,
				createdAt: message.createdAt,
				deleted: false,
				links: [],
			}}
			developer={{ name: memberName(author), avatarUrl: author.avatarUrl }}
		>
			{children}
		</ConversationMessage>
	);
}
