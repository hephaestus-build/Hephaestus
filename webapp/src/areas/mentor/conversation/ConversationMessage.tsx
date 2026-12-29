import { Link } from "@tanstack/react-router";
import type { ReactNode } from "react";

import type { ConversationEntry, ConversationLink } from "@/api/types.gen";
import { isModelAnswer } from "@/areas/mentor/lib/is-model-answer";
import {
	MessageAttribution,
	MessageText,
	messageLabel,
	type Speaker,
} from "@/components/patterns/conversation/MessageAttribution";
import { InlineLink } from "@/components/ui/inline-link";
import { Message, MessageContent, MessageFooter } from "@/components/ui/message";
import { ResultEvidence } from "@/integrations/citations/ResultEvidence";
import { conversationSource } from "@/integrations/items/conversation";
import { SourceLabel } from "@/integrations/items/SourceLabel";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";

import { AnswerUse } from "./AnswerUse";

/** The developer the conversation belongs to, as their messages are signed. */
export interface MessageAuthor {
	name: string;
	avatarUrl?: string;
}

/** What a message shows. An unsent message has no id or `seq` yet, so it is not a whole entry. */
type ShownMessage = Pick<
	ConversationEntry,
	"kind" | "surface" | "text" | "createdAt" | "editedAt" | "deleted" | "links" | "turnId"
> &
	Partial<Pick<ConversationEntry, "used">>;

function speakerOf(kind: ShownMessage["kind"], developer: MessageAuthor, ai: boolean): Speaker {
	switch (kind) {
		case "USER": {
			return { ...developer, kind: "member" };
		}
		case "ANSWER": {
			return { kind: "hephaestus", ai };
		}
		default: {
			return { kind: "unknown" };
		}
	}
}

/** Who wrote a message and when, such as "Hephaestus, 10:42". */
export function messageSubject(
	message: Pick<ShownMessage, "kind" | "createdAt">,
	developer: MessageAuthor = YOU,
): string {
	return messageLabel(speakerOf(message.kind, developer, false), message.createdAt);
}

/** A quoted source. Its link opens the reader's feedback on the work. */
function LinkBody({
	link,
	text,
	workspaceSlug,
}: {
	link: ConversationLink;
	text: string;
	workspaceSlug?: string;
}) {
	return (
		<>
			<MessageText>{text}</MessageText>
			{workspaceSlug !== undefined && link.kind === "RESULT" && (
				<ResultEvidence resultId={link.id} locator={{ piece: "HEADER" }} />
			)}
			{link.itemId !== undefined && workspaceSlug !== undefined && (
				<p className="text-sm">
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/feedback/$itemId"
								params={{ workspaceSlug, itemId: String(link.itemId) }}
							/>
						}
					>
						Your feedback on this work
					</InlineLink>
				</p>
			)}
		</>
	);
}

const YOU: MessageAuthor = { name: "You" };

export interface ConversationMessageProps {
	message: ShownMessage;
	/** The same subject as the message actions. */
	subject?: string;
	/** Signs the developer's own messages; Hephaestus's need none. */
	developer?: MessageAuthor;
	/** Groups a follow-up from the developer. Answers keep their identity and disclosure. */
	grouped?: boolean;
	/** The answer is still arriving. */
	streaming?: boolean;
	/** Shown under the words, such as a thread summary or where the turn stands. */
	children?: ReactNode;
	/** The message's actions, such as Copy, which a read-only conversation shows too. */
	actions?: ReactNode;
	/** The workspace the feedback Hephaestus showed links into; without it the work is not linked. */
	workspaceSlug?: string;
}

/** A personal conversation entry with its feedback links, source disclosure and actions. */
export function ConversationMessage({
	message,
	developer = YOU,
	subject = messageSubject(message, developer),
	grouped = false,
	streaming = false,
	children,
	actions,
	workspaceSlug,
}: ConversationMessageProps) {
	const origin = conversationSource(message.surface);
	// A link that the reader can no longer read carries only its kind and id, so it shows one line that names none of it.
	const links = message.links.flatMap((link): { link: ConversationLink; text?: string }[] => {
		if (!link.available) {
			return [{ link }];
		}
		return link.text !== undefined && hasText(link.text.trim()) ? [{ link, text: link.text }] : [];
	});
	return (
		<Message>
			<MessageAttribution
				createdAt={message.createdAt}
				speaker={speakerOf(message.kind, developer, isModelAnswer(message))}
				grouped={grouped}
			>
				{origin && <SourceLabel source={origin.source} />}
				{message.editedAt && <span className="font-normal">(edited)</span>}
			</MessageAttribution>
			<MessageContent>
				{message.deleted ? (
					<p className="text-sm text-muted-foreground italic">This message was deleted.</p>
				) : (
					<MessageText streaming={streaming}>{message.text}</MessageText>
				)}
				{!message.deleted &&
					links.map(({ link, text }) =>
						text === undefined ? (
							<p key={`${link.kind}:${link.id}`} className="text-sm text-muted-foreground">
								This source is no longer available.
							</p>
						) : (
							<LinkBody
								key={`${link.kind}:${link.id}`}
								link={link}
								text={text}
								workspaceSlug={workspaceSlug}
							/>
						),
					)}
				{!message.deleted && !streaming && message.used !== undefined && (
					<AnswerUse used={message.used} subject={subject} />
				)}
				{children}
				{rendersContent(actions) && (
					<MessageFooter>
						<div className="opacity-0 group-hover/message:opacity-100 focus-within:opacity-100 motion-safe:transition-opacity no-hover:opacity-100">
							{actions}
						</div>
					</MessageFooter>
				)}
			</MessageContent>
		</Message>
	);
}
