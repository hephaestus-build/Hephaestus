import { MessageSquareReplyIcon, ThumbsDownIcon, ThumbsUpIcon, Trash2Icon } from "lucide-react";
import type { ReactElement, ReactNode } from "react";

import type { ConversationEntry } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import { CopyButton } from "@/components/ui/copy-button";
import { Toggle } from "@/components/ui/toggle";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";

export type MessageVote = NonNullable<ConversationEntry["vote"]>;

export interface MessageActionsProps {
	/** The message's subject, as `messageSubject` writes it. Each control names it, so a screen reader tells one message's controls from another's. */
	subject: string;
	/** The words the copy action puts on the clipboard. */
	text: string;

	/** Offered on Hephaestus's messages: the developer's vote and how to change it. `null` clears it. */
	vote?: { value: MessageVote | undefined; onChange: (vote: MessageVote | null) => void };
	/** Offered on top-level messages. */
	onReply?: () => void;
	/** Offered on the developer's own messages. */
	onDelete?: () => void;
}

function Action({
	label,
	subject,
	onClick,
	children,
}: {
	label: string;
	subject: string;
	onClick: () => void;
	children: ReactNode;
}): ReactElement {
	return (
		<Tooltip>
			<TooltipTrigger
				render={
					<Button
						aria-label={`${label} (${subject})`}
						className="pointer-coarse:size-11"
						variant="quiet"
						size="icon"
						onClick={onClick}
					/>
				}
			>
				{children}
			</TooltipTrigger>
			<TooltipContent>{label}</TooltipContent>
		</Tooltip>
	);
}

function VoteAction({
	label,
	subject,
	pressed,
	onPressedChange,
	children,
}: {
	label: string;
	subject: string;
	pressed: boolean;
	onPressedChange: (pressed: boolean) => void;
	children: ReactNode;
}): ReactElement {
	return (
		<Tooltip>
			<TooltipTrigger
				render={
					<Toggle
						aria-label={`${label} (${subject})`}
						className="pointer-coarse:size-11"
						variant="quiet"
						size="icon"
						pressed={pressed}
						onPressedChange={onPressedChange}
						// A vote saves at once, so it is the person's to cast, not a page tool's.
						data-agent-confirm="Changes your vote on this answer."
					/>
				}
			>
				{children}
			</TooltipTrigger>
			<TooltipContent>{label}</TooltipContent>
		</Tooltip>
	);
}

/** Copy a message, reply to it or rate the answer. Press the selected vote again to clear it. */
export function MessageActions({ subject, text, vote, onReply, onDelete }: MessageActionsProps) {
	return (
		<div className="flex flex-wrap items-center gap-0.5">
			<div className="grid size-9 place-items-center pointer-coarse:size-11">
				<CopyButton value={text} aria-label={`Copy message (${subject})`} />
			</div>
			{vote && (
				<>
					<VoteAction
						subject={subject}
						label="Helpful"
						pressed={vote.value === "HELPFUL"}
						onPressedChange={(pressed) => vote.onChange(pressed ? "HELPFUL" : null)}
					>
						<ThumbsUpIcon />
					</VoteAction>
					<VoteAction
						subject={subject}
						label="Not helpful"
						pressed={vote.value === "NOT_HELPFUL"}
						onPressedChange={(pressed) => vote.onChange(pressed ? "NOT_HELPFUL" : null)}
					>
						<ThumbsDownIcon />
					</VoteAction>
				</>
			)}
			{onReply && (
				<Action subject={subject} label="Reply in thread" onClick={onReply}>
					<MessageSquareReplyIcon />
				</Action>
			)}
			{onDelete && (
				<Action subject={subject} label="Delete message" onClick={onDelete}>
					<Trash2Icon />
				</Action>
			)}
		</div>
	);
}
