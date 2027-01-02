import { Avatar, type Person } from "@/integrations/outline/components/Avatar";
import { Button } from "@/integrations/outline/components/Button";
import {
	Image,
	CaretDown,
	Done,
	Resolve,
	More,
	Smiley,
	Copy,
	Link,
} from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { formatNumber } from "@/lib/numbers";
import { UnreadBadge } from "./UnreadBadge";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export interface Reaction {
	emoji: string;
	people: readonly Person[];
	mine?: boolean;
}
export interface Comment {
	author: Person | null;
	time: string;
	createdAt?: number;
	edited?: boolean;
	text: string;
	reactions?: readonly Reaction[];
}
export interface Thread {
	root: Comment;
	anchor?: string;
	replies: readonly Comment[];
	resolution?: { by: Person; time: string };
}

export function Reactions({ reactions }: { reactions: readonly Reaction[] }) {
	return (
		<span className={styles.reactions}>
			{reactions.map((reaction) => (
				<span className={styles.reaction} data-mine={reaction.mine} key={reaction.emoji}>
					<span>{reaction.emoji}</span> {formatNumber(reaction.people.length)}
					<span className="sr-only"> {reaction.people.map((p) => p.name).join(", ")}</span>
				</span>
			))}
		</span>
	);
}

// Outline groups close replies even when the author changes.
// https://github.com/outline/outline/blob/797cab9c9d9536d06c08d2c34d103e1150c535ee/app/scenes/Document/components/Comments/CommentThreadItem.tsx
function showTimestamp(comment: Comment, previous?: Comment) {
	if (comment.createdAt === undefined || previous?.createdAt === undefined) {
		return true;
	}
	const interval = comment.createdAt - previous.createdAt;
	return interval === 0 || (interval > 15 * 60_000 && previous.time !== comment.time);
}

export function CommentThread({ thread }: { thread: Thread }) {
	const comments = [thread.root, ...thread.replies];
	return (
		<div className={styles.thread}>
			{comments.map((comment, index) => {
				const first = index === 0;
				const previous = comments[index - 1];
				const showTime = showTimestamp(comment, previous);
				const continuation =
					!first && comment.author !== null && previous?.author?.id === comment.author.id;
				return (
					<div className={styles.comment} key={index}>
						{continuation ? <span /> : <Avatar person={comment.author} />}
						<div className={styles.commentBody}>
							{(!continuation || showTime) && (
								<div className={styles.byline}>
									{!continuation && (
										<strong>
											<bdi>{comment.author?.name ?? "Unknown"}</bdi>
										</strong>
									)}
									{!continuation && showTime && " · "}
									{showTime && comment.time}
									{comment.edited === true && (!first || !thread.resolution) && " (edited)"}
								</div>
							)}
							{first && thread.anchor !== undefined && (
								<div className={styles.anchor} dir="auto">
									{thread.anchor}
								</div>
							)}
							<p dir="auto">{comment.text}</p>
							{comment.reactions && <Reactions reactions={comment.reactions} />}
						</div>
					</div>
				);
			})}
			{thread.resolution && (
				<div className={styles.resolution}>
					<Done size={iconSize.metadata} />
					<span>
						Resolved by <bdi>{thread.resolution.by.name}</bdi> · {thread.resolution.time}
					</span>
				</div>
			)}
		</div>
	);
}

export function unresolvedCount(threads: readonly Thread[]) {
	let count = 0;
	for (const thread of threads) {
		if (!thread.resolution) {
			count += 1 + thread.replies.length;
		}
	}
	return count;
}

export function Comments({
	threads,
	filter,
	reply,
}: {
	reply?: { person: Person; text: string };
	threads: readonly Thread[];
	filter: "Order in doc" | "Most recent" | "Resolved";
}) {
	const resolved = filter === "Resolved";
	const visible = threads.filter((thread) => Boolean(thread.resolution) === resolved);
	return (
		<div className={styles.comments}>
			<div className={styles.between}>
				<strong>Comments</strong>
				<span className={styles.row}>
					{resolved && <Done size={iconSize.metadata} />}
					{filter}
					<CaretDown size={iconSize.disclosure} />
				</span>
			</div>
			{visible.length > 0 ? (
				visible.map((thread, index) => (
					<div key={index}>
						<CommentThread thread={thread} />
						{reply && !resolved && index === 0 && <CommentDraft mode="reply" {...reply} />}
					</div>
				))
			) : (
				<p className={styles.muted}>{resolved ? "No resolved comments" : "No comments yet"}</p>
			)}
		</div>
	);
}

export function CommentDraft({
	person,
	mode,
	anchor,
	text,
}: {
	person: Person;
	mode: "comment" | "reply";
	anchor?: string;
	text: string;
}) {
	return (
		<div className={styles.comment}>
			<Avatar person={person} />
			<div className={styles.commentBody}>
				{anchor !== undefined && <div className={styles.anchor}>{anchor}</div>}
				<p>{text}</p>
				<div className={styles.between}>
					<span className={styles.row}>
						<Button label={mode === "reply" ? "Reply" : "Post"} />
						<span>Cancel</span>
					</span>
					<span role="img" aria-label="Upload image">
						<Image />
					</span>
				</div>
			</div>
		</div>
	);
}

export function ThreadMenu({ resolved }: { resolved: boolean }) {
	return (
		<div className={styles.threadMenu}>
			<span className={styles.toolbar}>
				{!resolved && (
					<>
						<span role="img" aria-label="Mark as resolved">
							<Resolve size={iconSize.inline} />
						</span>
						<Smiley size={iconSize.action} />
					</>
				)}
				<More size={iconSize.action} />
			</span>
			{resolved && (
				<div className={styles.menu}>
					<div>
						<Resolve />
						Mark as unresolved
					</div>
					<div>
						<Copy />
						Copy
					</div>
					<div>
						<Link />
						Copy link
					</div>
				</div>
			)}
		</div>
	);
}

const notifications = {
	comment: "left a comment on",
	resolved: "resolved a comment on",
	mention: "mentioned you in",
	group: "mentioned your group in",
	share: "shared",
	access: "is requesting access to",
};

export function Notification({
	actor,
	action,
	title,
	time,
	collection,
	text,
}: {
	actor: Person;
	action: keyof typeof notifications;
	title: string;
	time: string;
	collection: string;
	text?: string;
}) {
	return (
		<div className={styles.notification}>
			<Avatar person={actor} />
			<div>
				<p>
					<strong>
						<bdi>{actor.name}</bdi>
					</strong>{" "}
					{notifications[action]}{" "}
					<strong>
						<bdi>{title}</bdi>
					</strong>
				</p>
				<div className={styles.meta}>
					{time} · {collection}
				</div>
				{text !== undefined && (
					<p className={styles.notificationExcerpt} dir="auto">
						{text}
					</p>
				)}
			</div>
			<UnreadBadge />
		</div>
	);
}
