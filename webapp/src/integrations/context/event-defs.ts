import {
	CheckCheckIcon,
	CircleDotIcon,
	CircleSlashIcon,
	ClockIcon,
	EyeIcon,
	EyeOffIcon,
	GitCommitHorizontalIcon,
	GitMergeIcon,
	HistoryIcon,
	MessageSquareIcon,
	MessageSquareDashedIcon,
	MessageSquareOffIcon,
	MessagesSquareIcon,
	PencilIcon,
	RotateCcwIcon,
	SmileIcon,
	SmilePlusIcon,
	SendIcon,
	ThumbsDownIcon,
	UserCheckIcon,
} from "lucide-react";
import { definitionFor } from "@/components/patterns/status/status-def";
import { capitalise } from "@/lib/text";
import type { ContextWords, EventWords } from "./context";

/** The events that the tools share. A tool can give its own word and icon. */
const EVENT_DEFS = {
	opened: { label: "Opened", icon: CircleDotIcon },
	ready: { label: "Marked ready", icon: SendIcon },
	edited: { label: "Edited", icon: PencilIcon },
	new_version: { label: "New version", icon: GitCommitHorizontalIcon },
	merged: { label: "Merged", icon: GitMergeIcon },
	closed: { label: "Closed", icon: CircleSlashIcon },
	reopened: { label: "Reopened", icon: RotateCcwIcon },
	review_requested: { label: "Review requested", icon: EyeIcon },
	review_request_removed: { label: "Review request removed", icon: EyeOffIcon },
	review_submitted: { label: "Reviewed", icon: UserCheckIcon },
	approval_withdrawn: { label: "Approval withdrawn", icon: ThumbsDownIcon },
	comment_added: { label: "Commented", icon: MessageSquareIcon },
	comment_edited: { label: "Comment edited", icon: MessageSquareDashedIcon },
	comment_removed: { label: "Comment removed", icon: MessageSquareOffIcon },
	thread_resolved: { label: "Thread resolved", icon: CheckCheckIcon },
	thread_reopened: { label: "Thread reopened", icon: MessagesSquareIcon },
	reaction_added: { label: "Reaction added", icon: SmilePlusIcon },
	reaction_removed: { label: "Reaction removed", icon: SmileIcon },
	settled: { label: "Nobody wrote for a while", icon: ClockIcon },
} as const satisfies Record<string, EventWords>;

/** An event that neither the tool nor the common list names is still shown, under its own name. */
export function eventWords(type: string, words?: ContextWords): EventWords {
	return (
		definitionFor(words?.events ?? {}, type, undefined) ??
		definitionFor(EVENT_DEFS, type, {
			label: capitalise(type.slice(type.indexOf(".") + 1).replaceAll("_", " ")),
			icon: HistoryIcon,
		})
	);
}
