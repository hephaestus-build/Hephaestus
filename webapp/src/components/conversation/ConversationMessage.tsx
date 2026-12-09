import { Link } from "@tanstack/react-router";
import { CalendarDays } from "lucide-react";
import type { ReactNode } from "react";

import type {
	ConversationEntry,
	ConversationLink,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { InlineLink } from "@/components/common/InlineLink";
import { UNKNOWN_STATUS_DEF } from "@/components/common/status-def";
import { UNTRUSTED_MARKDOWN_PROSE, UntrustedMarkdown } from "@/components/common/UntrustedMarkdown";
import { SlackIcon } from "@/components/icons/brand";
import { Avatar, AvatarFallback, AvatarImage } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { Bubble, BubbleContent } from "@/components/ui/bubble";
import { Message, MessageContent, MessageFooter, MessageHeader } from "@/components/ui/message";
import { getInitials } from "@/lib/avatar";
import { formatTime } from "@/lib/dates";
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
	"kind" | "surface" | "text" | "createdAt" | "editedAt" | "deleted" | "links"
> &
	Partial<Pick<ConversationEntry, "used">>;

/** Marks a message written in Slack, so the reader knows where the conversation happened. */
function SurfaceMarker({ surface }: Pick<ConversationEntry, "surface">) {
	if (surface !== "SLACK") {
		return null;
	}
	return (
		<span className="inline-flex items-center gap-1 font-normal">
			<SlackIcon className="size-3" />
			Slack
		</span>
	);
}

function authorName(message: Pick<ShownMessage, "kind">, developer: MessageAuthor): string {
	switch (message.kind) {
		case "USER": {
			return developer.name;
		}
		case "DIGEST": {
			return "Weekly digest";
		}
		case "ANSWER": {
			return "Hephaestus";
		}
		// A kind that this build does not know: name no author for it.
		default: {
			return "Message";
		}
	}
}

/** Who wrote a message and when, such as "Hephaestus, 10:42". */
export function messageSubject(
	message: Pick<ShownMessage, "kind" | "createdAt">,
	developer: MessageAuthor = YOU,
): string {
	return `${authorName(message, developer)}, ${formatTime(message.createdAt)}`;
}

function authorOf(message: ShownMessage, developer: MessageAuthor) {
	if (message.kind === "USER") {
		return {
			name: developer.name,
			avatar: (
				<Avatar>
					{hasText(developer.avatarUrl) && <AvatarImage src={developer.avatarUrl} alt="" />}
					<AvatarFallback>{getInitials(developer.name)}</AvatarFallback>
				</Avatar>
			),
		};
	}
	return {
		name: authorName(message, developer),
		avatar: (
			<Avatar>
				<AvatarFallback className="bg-background text-foreground">
					<AuthorMark kind={message.kind} />
				</AvatarFallback>
			</Avatar>
		),
	};
}

function AuthorMark({ kind }: Pick<ShownMessage, "kind">) {
	if (kind === "DIGEST") {
		return <CalendarDays aria-hidden className="size-5" />;
	}
	if (kind === "ANSWER") {
		return <HephaestusMark size={24} pad={2} />;
	}
	const UnknownIcon = UNKNOWN_STATUS_DEF.icon;
	return <UnknownIcon aria-hidden className="size-5" />;
}

/** One below the `h2` that heads each place a message shows: the conversation page, the thread panel and the Hephaestus panel. */
const HEADING_LEVEL = 3;

function MessageBody({ message, streaming }: { message: ShownMessage; streaming: boolean }) {
	if (message.deleted) {
		return <p className="text-sm text-muted-foreground italic">This message was deleted.</p>;
	}
	// A weekly digest's stored line is for Hephaestus; the digest shows as its card, in `children`.
	if (message.kind === "DIGEST" || !hasText(message.text)) {
		return null;
	}
	return (
		<Bubble variant="ghost">
			<BubbleContent className={UNTRUSTED_MARKDOWN_PROSE} dir="auto">
				{streaming ? (
					<UntrustedMarkdown streaming headingLevel={HEADING_LEVEL}>
						{message.text}
					</UntrustedMarkdown>
				) : (
					<UntrustedMarkdown headingLevel={HEADING_LEVEL}>{message.text}</UntrustedMarkdown>
				)}
			</BubbleContent>
		</Bubble>
	);
}

/**
 * A result, problem or feedback Hephaestus showed, in Hephaestus's words, as main's chat shows a shown link: a
 * bubble of its own. The work it is about links to the developer's feedback on that work.
 */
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
			<Bubble variant="ghost">
				<BubbleContent className={UNTRUSTED_MARKDOWN_PROSE} dir="auto">
					<UntrustedMarkdown headingLevel={HEADING_LEVEL}>{text}</UntrustedMarkdown>
				</BubbleContent>
			</Bubble>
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
	/** Signs the developer's own messages; Hephaestus's need none. */
	developer?: MessageAuthor;
	/** Groups a follow-up from the developer. Answers and digests keep their identity and disclosure. */
	grouped?: boolean;
	/** The answer is still arriving. */
	streaming?: boolean;
	/** Shown under the words, such as a weekly digest's card, a thread summary, or where the turn stands. */
	children?: ReactNode;
	/** The message's actions, such as Copy, which a read-only conversation shows too. */
	actions?: ReactNode;
	/** The workspace the feedback Hephaestus showed links into; without it the work is not linked. */
	workspaceSlug?: string;
}

/**
 * One message, laid out as a direct-message row: every row left-aligned, with the author's avatar,
 * name and time.
 *
 * The avatar is the registry `Avatar`, not `MessageAvatar`: that one sits at the foot of a message
 * bubble and lifts above the footer, where a row reads from its top.
 */
export function ConversationMessage({
	message,
	developer = YOU,
	grouped = false,
	streaming = false,
	children,
	actions,
	workspaceSlug,
}: ConversationMessageProps) {
	const author = authorOf(message, developer);
	const groupedAuthor = grouped && message.kind === "USER";
	// A link that the reader can no longer read carries only its kind and id, so it shows one line that names none of it.
	const links = message.links.flatMap((link): { link: ConversationLink; text?: string }[] => {
		if (!link.available) {
			return [{ link }];
		}
		return link.text !== undefined && hasText(link.text.trim()) ? [{ link, text: link.text }] : [];
	});
	return (
		<Message className="gap-3">
			<div className="w-8 shrink-0 pt-0.5">{!groupedAuthor && author.avatar}</div>
			<MessageContent>
				{groupedAuthor ? (
					<span className="sr-only">{messageSubject(message, developer)}</span>
				) : (
					<MessageHeader className="gap-2">
						<span className="text-sm font-semibold text-foreground">
							<bdi>{author.name}</bdi>
						</span>
						{message.kind === "ANSWER" && <Badge variant="muted">AI</Badge>}
						<time dateTime={message.createdAt.toISOString()}>{formatTime(message.createdAt)}</time>
						<SurfaceMarker surface={message.surface} />
						{message.editedAt && <span className="font-normal">(edited)</span>}
					</MessageHeader>
				)}
				<MessageBody message={message} streaming={streaming} />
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
					<AnswerUse used={message.used} answeredAt={message.createdAt} text={message.text} />
				)}
				{children}
				{rendersContent(actions) && <MessageFooter>{actions}</MessageFooter>}
			</MessageContent>
		</Message>
	);
}
