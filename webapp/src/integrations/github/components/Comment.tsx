import { cn } from "cn";
import type { ReactElement, ReactNode } from "react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { metrics } from "@/integrations/github/foundations/metrics";
import { GitHubAvatar, type GitHubActor } from "./Identity";
import { Label as Badge } from "./Label";
import s from "@/integrations/github/foundations/Primer.module.css";
import t from "@/integrations/github/items/pull-request/Conversation.module.css";

const emoji = {
	"+1": "👍",
	"-1": "👎",
	laugh: "😄",
	hooray: "🎉",
	confused: "😕",
	heart: "❤️",
	rocket: "🚀",
	eyes: "👀",
};
export interface GitHubReaction {
	content: keyof typeof emoji;
	count: number;
	viewerHasReacted?: boolean;
}
export function GitHubReactions({ items }: { items: readonly GitHubReaction[] }) {
	return (
		<span className={cn(s.base, s.line)}>
			{items.map((item) => (
				<span
					className={s.reaction}
					key={item.content}
					data-mine={item.viewerHasReacted === true || undefined}
				>
					<span className={s.emote}>{emoji[item.content]}</span>
					{item.count}
					{item.viewerHasReacted === true && <span className="sr-only"> including you</span>}
				</span>
			))}
		</span>
	);
}

export interface GitHubCommentData<Body = string> {
	author: GitHubActor;
	when?: string | ReactElement;
	whenUrl?: string;
	body: Body;
	quote?: string;
	edited?: boolean;
	reactions?: readonly GitHubReaction[];
}
export function GitHubComment({
	comment,
	thread = false,
	children,
	register = "native",
}: {
	comment: GitHubCommentData<string | ReactElement>;
	thread?: boolean;
	children?: ReactNode;
	register?: Register;
}) {
	const { author, when, body, quote, edited, reactions } = comment;
	const compact = register === "compact";
	const flat = compact || thread;
	return (
		<div className={cn(s.base, s.frame, compact && s.compact)}>
			<div className={t.comment} data-compact={flat || undefined}>
				<GitHubAvatar actor={author} size={flat ? metrics.inline : metrics.portrait} />
				<div className={flat ? s.stack : s.box}>
					<div className={cn(s.group, s.muted, !flat && s.head)}>
						{!flat && (
							<span className={t.inlineAvatar}>
								<GitHubAvatar actor={author} size={metrics.inline} />
							</span>
						)}
						<bdi className={cn(s.at, t.author)}>{author.login}</bdi>
						{when !== undefined && (
							<span>
								{!thread && (
									<span className={compact ? undefined : t.verb}>commented{"\u00A0"}</span>
								)}
								<ProviderLink href={comment.whenUrl}>{when}</ProviderLink>
							</span>
						)}
						{edited === true && <small>• edited</small>}
						{author.kind === "bot" && <Badge text="bot" tone="secondary" />}
						{author.role && (
							<span className={s.end}>
								<Badge text={author.role} tone="secondary" />
							</span>
						)}
					</div>
					<div className={cn(s.stack, !flat && s.pad)}>
						{children}
						{quote !== undefined && (
							<blockquote className={t.quote} dir="auto">
								{quote}
							</blockquote>
						)}
						{body === "" && !thread && <em className={s.muted}>No description provided.</em>}
						{typeof body === "string"
							? body !== "" && (
									<p dir="auto" className={t.body}>
										{body}
									</p>
								)
							: body}
						{reactions && reactions.length > 0 && <GitHubReactions items={reactions} />}
					</div>
				</div>
			</div>
		</div>
	);
}
