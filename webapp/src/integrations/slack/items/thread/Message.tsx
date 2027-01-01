import { cn } from "cn";
import type { ReactNode, ReactElement } from "react";
import { InlineLink } from "@/components/ui/inline-link";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { Avatar as Photo } from "@/integrations/slack/components/Avatar";
import { AvatarStack } from "@/integrations/slack/components/AvatarStack";
import { Code } from "@/integrations/slack/components/Code";
import { Emoji } from "@/integrations/slack/components/Emoji";
import { Link } from "@/integrations/slack/components/Link";
import { messageState } from "@/integrations/slack/components/states";
import { Timestamp, Edited } from "@/integrations/slack/components/Timestamp";
import { Later, Pin, Reaction, Thread } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import { formatNumber } from "@/lib/numbers";
import { Mention } from "./Mention";
import { Name } from "./Name";
import type { Person } from "./Person";
import { type ReactionInfo, ReactionPill } from "./Reaction";
import m from "./message.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export type Inline =
	| string
	| {
			kind: "mention" | "attention" | "code" | "link" | "bold" | "highlight" | "strike" | "italic";
			text: string;
	  };
export type Body = string | readonly Inline[];
export interface Replies {
	count: number;
	people?: readonly Person[];
	last?: string;
}
export interface PostedMessage {
	state: "sent" | "edited";
	selectedThread?: boolean;
	highlight?: boolean;
	author?: Person;
	time?: string | Date;
	/** The shared clock. With it, a dated message shows how long ago it was sent. */
	now?: number;
	timeUrl?: string;
	timeLink?: ReactElement;
	text: Body;
	reactions?: readonly ReactionInfo[];
	replies?: Replies;
	broadcast?: { view: "channel"; root: string } | { view: "thread"; channel: string };
	notice?: { pinnedBy: string } | "Saved" | "Only visible to you";
}
export type MessageInfo =
	| PostedMessage
	| { state: "deleted" | "unavailable" }
	| { state: "unknown"; label: string };

export function RichText({ text }: { text: Body }) {
	if (typeof text === "string") {
		return text;
	}
	return text.map(renderPart);
}
function renderPart(part: Inline, key: number) {
	if (typeof part === "string") {
		return part;
	}
	const { kind, text: value } = part;
	switch (kind) {
		case "code": {
			return <Code key={key} text={value} />;
		}
		case "bold": {
			return <b key={key}>{value}</b>;
		}
		case "highlight": {
			return (
				<mark key={key} className={m.hit}>
					{value}
				</mark>
			);
		}
		case "strike": {
			return <s key={key}>{value}</s>;
		}
		case "italic": {
			return <i key={key}>{value}</i>;
		}
		case "link": {
			return <Link key={key} text={value} />;
		}
		case "mention":
		case "attention": {
			return <Mention key={key} kind={kind} text={value} />;
		}
	}
}

export function SlackReactions({
	items,
	register = "native",
}: {
	items: readonly ReactionInfo[];
	register?: Register;
}) {
	const visible = items.filter(({ count }) => Number.isSafeInteger(count) && count > 0);
	if (visible.length === 0) {
		return null;
	}
	return (
		<div className={cn(s.root, s.row, m.reactions)} data-register={register}>
			{visible.map((reaction) => (
				<ReactionPill key={reaction.emoji.name} reaction={reaction} />
			))}
			{register === "native" && (
				<span className={m.add} role="img" aria-label="Add reaction">
					<Reaction />
				</span>
			)}
		</div>
	);
}

export function replyCount(count: number) {
	return formatNumber(count) + (count === 1 ? " reply" : " replies");
}
export function SlackReplies({
	replies,
	register = "native",
}: {
	replies: Replies;
	register?: Register;
}) {
	if (replies.count <= 0) {
		return null;
	}
	return (
		<div className={cn(s.root, s.row, m.replies)} data-register={register}>
			{replies.people !== undefined && replies.people.length > 0 ? (
				<AvatarStack members={{ people: replies.people }} small={register === "compact"} />
			) : (
				<Thread size={icon.inline} />
			)}
			<strong>{replyCount(replies.count)}</strong>
			{replies.last !== undefined && <span className={s.meta}>Last reply {replies.last}</span>}
		</div>
	);
}

export function SlackMessage({
	message,
	register = "native",
	children,
}: {
	message: MessageInfo;
	register?: Register;
	children?: ReactNode;
}) {
	const compact = register === "compact";
	const def = messageState[message.state];
	if (message.state !== "sent" && message.state !== "edited") {
		return (
			<div data-register={register} className={cn(s.root, s.row, def.ink, m.absent)}>
				<def.icon size={compact ? icon.inline : icon.back} aria-hidden />
				<em>{message.state === "unknown" ? message.label || def.label : def.label}</em>
			</div>
		);
	}
	const { author, time, notice, broadcast, text, replies, reactions } = message;
	const timestamp = time !== undefined && <Timestamp time={time} now={message.now} />;
	const stamp =
		time !== undefined &&
		(message.timeLink ? (
			<InlineLink render={message.timeLink} tone="inherit">
				{timestamp}
			</InlineLink>
		) : (
			<ProviderLink href={message.timeUrl}>{timestamp}</ProviderLink>
		));
	return (
		<div
			className={cn(s.root, m.message, !compact && s.surface)}
			data-register={register}
			data-selected={message.selectedThread}
			data-hover={message.highlight}
			data-note={typeof notice === "object" ? "pinned" : notice}
		>
			{message.selectedThread === true && <span className="sr-only">Selected thread</span>}
			{notice !== undefined && (
				<div className={cn(m.notice, s.meta)}>
					{typeof notice === "string" ? (
						<>
							{notice === "Saved" && <Later size={icon.caret} />}
							{notice}
						</>
					) : (
						<>
							<Pin size={icon.caret} />
							Pinned by {notice.pinnedBy}
						</>
					)}
				</div>
			)}
			{compact && time !== undefined && <span className={m.timeColumn}>{stamp}</span>}
			{!compact && author && <Photo person={author} />}
			<div className={m.content}>
				{broadcast?.view === "thread" && (
					<div className={s.meta}>
						<messageState.broadcast.icon size={icon.meta} />
						{messageState.broadcast.label} <b>#{broadcast.channel}</b>
					</div>
				)}
				{(author !== undefined || time !== undefined) && (
					<span className={m.byline}>
						{author && <Name person={author} />}
						{!compact && stamp}
					</span>
				)}
				{broadcast?.view === "channel" && (
					<span className={m.context}>
						replied to a thread <span className={s.blue}>{broadcast.root}</span>
					</span>
				)}
				<div className={m.body} dir="auto">
					<RichText text={text} />
					{message.state === "edited" && <Edited />}
				</div>
				{children}
				{reactions && <SlackReactions items={reactions} register={register} />}
				{replies && <SlackReplies replies={replies} register={register} />}
			</div>
		</div>
	);
}

export function ReactionDetail({
	reaction,
	names,
	register = "native",
}: {
	reaction: ReactionInfo;
	names: readonly string[];
	register?: Register;
}) {
	const others = reaction.count - names.length;
	const actors =
		names.length > 0
			? names.join(", ")
			: `${formatNumber(reaction.count)} ${reaction.count === 1 ? "person" : "people"}`;
	return (
		<div data-register={register} className={cn(s.root, s.stack, m.detail)}>
			<div className={m.emoji}>
				<Emoji emoji={reaction.emoji} />
			</div>
			<span>
				<b>
					{actors}
					{names.length > 0 &&
						others > 0 &&
						` and ${formatNumber(others)}${others === 1 ? " other" : " others"}`}
				</b>{" "}
				reacted with :{reaction.emoji.name}:
			</span>
			<Reaction size={icon.inline} />
		</div>
	);
}
