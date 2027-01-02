import type { ReactNode, ReactElement } from "react";
import type { ConversationEntry, ConversationTurn } from "@/api/types.gen";
import type { PendingMessage } from "./conversation-entry";
import type { MessageAuthor } from "./ConversationMessage";
import type { MessageVote } from "./MessageActions";

/** The older messages above the loaded ones. */
export type EarlierMessages =
	| { status: "none" }
	| { status: "available"; onLoad: () => void }
	| { status: "loading" }
	| { status: "error"; onRetry: () => void };

export interface ReadyTimeline {
	status: "ready";
	/** Stored messages of this scope, oldest first. */
	entries: ConversationEntry[];
	/** The developer's messages the server has not stored yet. */
	pending: PendingMessage[];
	/** Queued and running turns of this scope, oldest first. */
	turns: ConversationTurn[];
	earlier: EarlierMessages;
}

export type ConversationTimelineState =
	| { status: "loading" }
	| { status: "error"; onRetry: () => void }
	| ReadyTimeline;

/**
 * A thread: `missing` when the server has no such message of the developer's. A deleted message
 * still leads its thread, which keeps its replies.
 */
export type ConversationThreadState =
	| { status: "loading" }
	| { status: "error"; onRetry: () => void }
	| { status: "missing" }
	| { status: "ready"; parent: ConversationEntry; timeline: ReadyTimeline };

/** Where a thread opened from a message puts focus: its composer to reply, or its heading to read. */
export type ThreadFocus = "composer" | "heading";

export interface TimelineActions {
	onVote: (entry: ConversationEntry, vote: MessageVote | null) => void;
	onDelete: (entry: ConversationEntry) => void;
	onStop: (turnId: string) => void;
	/** Removes a message that the server did not store from this device. */
	onDiscardSend: (requestId: string) => void;
	/**
	 * Asking Hephaestus again. Absent while the developer cannot ask, such as when their AI choice keeps
	 * Hephaestus from answering: then no message offers Reply in thread, Try again or Retry.
	 */
	ask?: {
		onRetrySend: (requestId: string) => void;
		/** Asks a question again whose turn failed. */
		onTryAgain: (question: ConversationEntry) => void;
	};
}

/** A thread has its own URL on the conversation page. In the drawer it replaces the main view. */
export type ThreadActions = {
	onReply: () => void;
} & ({ link: ReactElement } | { onRead: () => void });

export interface ConversationTimelineProps {
	/** Names the scroll region: the conversation, or one thread. */
	label: string;
	/** The workspace the links in messages open in. */
	workspaceSlug: string;
	/**
	 * The name of that workspace, which the AI disclosure under the messages names as the one that
	 * uses Hephaestus. Absent while it is not read yet.
	 */
	workspaceName?: string;
	state: ConversationTimelineState;
	developer: MessageAuthor;

	/** The developer's writes. A read-only conversation passes none. */
	actions?: TimelineActions;
	/** Top level only: the threads on its messages. A thread passes none, since threads do not nest. */
	threadActions?: (parentEntryId: string) => ThreadActions;
	/** Above the messages: a thread's parent message. */
	lead?: ReactNode;
	/** Shown when the scope has no message yet. */
	empty?: ReactNode;
	/**
	 * Below the messages once they are read. While the first read loads or has failed, a message sent
	 * then has no page to land in, so it would not show; the skeleton or Retry stands in. A composer
	 * with a `draftKey` keeps its words, so it gives them back once the messages are read.
	 */
	composer?: ReactNode;
	/** The live stream keeps failing and is reconnecting. */
	livePaused?: boolean;
	/** A message to bring into view, from a link. */
	jumpTo?: string;
}
