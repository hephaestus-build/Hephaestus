import { MessageSquareOffIcon } from "lucide-react";
import type { ContextWords } from "@/domain/items/context/context";
import {
	Broadcast,
	ChannelArchive,
	Group,
	Message,
	Pin,
	Reaction,
	Thread,
	Write,
} from "@/integrations/slack/foundations/glyphs";

/** What Slack has besides the common types, and its own word where it has one. */
export const context = {
	relations: {
		quotes: { from: "Shares", to: "Shared in" },
		"slack.thread_broadcast": {
			group: "conversation",
			from: "Also sent to",
			to: "Reply also sent here",
		},
		"slack.pinned_to": { group: "structure", from: "Pinned to", to: "Pinned" },
	},
	events: {
		opened: { label: "Posted first message", icon: Message },
		comment_added: { label: "Replied", icon: Thread },
		comment_edited: { label: "Message edited", icon: Write },
		comment_removed: { label: "Message removed", icon: MessageSquareOffIcon },
		reaction_added: { label: "Reaction added", icon: Reaction },
		"slack.channel_join": { label: "Joined the channel", icon: Group },
		"slack.channel_leave": { label: "Left the channel", icon: Group },
		"slack.thread_broadcast": { label: "Also sent to the channel", icon: Broadcast },
		"slack.pinned_item": { label: "Pinned", icon: Pin },
		"slack.channel_archive": { label: "Channel archived", icon: ChannelArchive },
	},
	parts: { comment: "message", attachment: "file" },
} satisfies ContextWords;
