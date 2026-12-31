import type { ComponentType } from "react";
import { sources } from "@/integrations/slack/foundations/Brand/sources";
import s from "@/integrations/slack/foundations/Colors.module.css";

const notes = {
	Reference: {
		source: sources.event,
		hint: "Link to a Slack message from a sentence in Hephaestus.",
	},
	Mark: {
		source: sources.brand,
		hint: "Identify Slack beside a workspace or reference.",
	},
	Avatar: {
		source: sources.status,
		hint: "Distinguish a message author from a participant.",
	},
	AvatarStack: {
		source: sources.thread,
		hint: "Line up reply authors or overlap channel members.",
	},
	Badge: {
		source: sources.types,
		hint: "Identify an app, a workflow or a guest.",
	},
	Name: {
		source: sources.status,
		hint: "Keep a display name with its badge and status.",
	},
	Presence: {
		source: sources.status,
		hint: "Show availability independently of a custom status.",
	},
	Counter: {
		source: sources.unread,
		hint: "Distinguish mentions from unread activity.",
	},
	Timestamp: {
		source: sources.display,
		hint: "Show a channel time or a dated thread time.",
	},
	Mention: {
		source: sources.mention,
		hint: "Distinguish a person, a direct mention and an ambiguous match.",
	},
	External: {
		source: sources.connect,
		hint: "Name the organization that can read a channel.",
	},
	Emoji: {
		source: sources.custom,
		hint: "Name a workspace emoji for a screen reader.",
	},
	Reaction: {
		source: sources.count,
		hint: "Show how many people reacted and whether you joined.",
	},
	Code: {
		source: sources.format,
		hint: "Keep identifiers and code blocks literal.",
	},
	Link: {
		source: sources.richText,
		hint: "Open a supplied HTTPS address or keep its title as text.",
	},
	Message: {
		source: sources.schedule,
		hint: "Show the author, text and the original send time.",
	},
	Channel: {
		source: sources.channel,
		hint: "Name the channel and show its access and archive state.",
	},
	Profile: {
		source: sources.status,
		hint: "Recognize the person behind a name or mention.",
	},
	File: {
		source: sources.file,
		hint: "Show an attachment beside the message that shared it.",
	},
	MessageEvidence: {
		source: sources.reply,
		hint: "Show an attributed message and only the reply details we know.",
	},
	MessagePreview: {
		source: sources.event,
		hint: "Preview an edited message without repeating its title.",
	},
};
export function partDocs(key: keyof typeof notes) {
	const { hint, source } = notes[key];
	return { description: { component: `${hint} [Slack reference](${source})` } };
}
export function sampleSurface(Story: ComponentType) {
	return (
		<div className={s.root}>
			<Story />
		</div>
	);
}
