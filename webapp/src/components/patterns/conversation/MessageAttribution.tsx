import type { ReactNode } from "react";

import { HephaestusMark } from "@/components/brand/HephaestusMark";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { UNKNOWN_STATUS_DEF } from "@/components/patterns/status/status-def";
import { Avatar, AvatarFallback, PersonAvatar } from "@/components/ui/avatar";
import { Badge } from "@/components/ui/badge";
import { Bubble, BubbleContent } from "@/components/ui/bubble";
import { MessageAvatar, MessageHeader } from "@/components/ui/message";
import { formatTime } from "@/lib/dates";
import { hasText } from "@/lib/text";

export type Speaker =
	| { kind: "member"; name: string; avatarUrl?: string }
	| { kind: "hephaestus"; ai: boolean }
	| { kind: "unknown" };

function speakerName(speaker: Speaker) {
	switch (speaker.kind) {
		case "member": {
			return speaker.name;
		}
		case "hephaestus": {
			return "Hephaestus";
		}
		case "unknown": {
			return "Message";
		}
	}
}

/** A spoken label for a grouped message or the controls that act on it. */
export function messageLabel(speaker: Speaker, createdAt: Date) {
	return `${speakerName(speaker)}, ${formatTime(createdAt)}`;
}

function SpeakerAvatar({ speaker }: { speaker: Speaker }) {
	if (speaker.kind === "member") {
		return <PersonAvatar person={speaker} />;
	}
	const UnknownIcon = UNKNOWN_STATUS_DEF.icon;
	return (
		<Avatar>
			<AvatarFallback className="bg-background text-foreground">
				{speaker.kind === "hephaestus" ? (
					<HephaestusMark size={24} />
				) : (
					<UnknownIcon aria-hidden className="size-5" />
				)}
			</AvatarFallback>
		</Avatar>
	);
}

/** Render each passage with the same Markdown restrictions, including text from a cited source. */
export function MessageText({ children, streaming }: { children: string; streaming?: boolean }) {
	if (!hasText(children)) {
		return null;
	}
	return (
		<Bubble variant="ghost">
			<BubbleContent className={UNTRUSTED_MARKDOWN_PROSE} dir="auto">
				<UntrustedMarkdown streaming={streaming} headingLevel={3}>
					{children}
				</UntrustedMarkdown>
			</BubbleContent>
		</Bubble>
	);
}

export interface MessageAttributionProps {
	speaker: Speaker;
	createdAt: Date;
	grouped?: boolean;
	/** Origin and edit history, when available. */
	children?: ReactNode;
}

/**
 * Who wrote a message and when, above its text.
 *
 * **Use it** for each message in a conversation with Hephaestus.
 * **Not for** the text of the message: use `MessageText`. Not for a message from a connected tool, such as a Slack thread: its integration draws it.
 *
 * Consecutive messages of one member share a byline. Each answer of Hephaestus keeps its name and its AI
 * label. `children` holds the origin and the edit history, when they exist.
 */
export function MessageAttribution({
	speaker,
	createdAt,
	grouped = false,
	children,
}: MessageAttributionProps) {
	if (grouped && speaker.kind === "member") {
		return (
			<>
				<MessageAvatar aria-hidden />
				<span className="sr-only">{messageLabel(speaker, createdAt)}</span>
			</>
		);
	}
	return (
		<>
			<MessageAvatar aria-hidden>
				<SpeakerAvatar speaker={speaker} />
			</MessageAvatar>
			<MessageHeader>
				<bdi>{speakerName(speaker)}</bdi>
				{speaker.kind === "hephaestus" && speaker.ai && <Badge variant="muted">AI</Badge>}
				<time dateTime={createdAt.toISOString()}>{formatTime(createdAt)}</time>
				{children}
			</MessageHeader>
		</>
	);
}
