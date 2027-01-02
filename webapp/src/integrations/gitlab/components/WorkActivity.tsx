import { cn } from "cn";
import { use, type MouseEvent, type ReactNode } from "react";
import type { WorkReply, WorkReviewThread } from "@/api/types.gen";
import {
	UNTRUSTED_MARKDOWN_PROSE,
	UntrustedMarkdown,
} from "@/components/patterns/content/UntrustedMarkdown";
import { ArrivalTarget, ItemArrival } from "@/domain/items/ArrivalTarget";
import { GitLabCommentsIcon } from "@/integrations/gitlab/foundations/gitlab-icons";
import { DocCode } from "@/integrations/gitlab/foundations/glyphs";
import { glSize } from "@/integrations/gitlab/foundations/scale";
import { timeAgo } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { formatNumber } from "@/lib/numbers";
import { noteActor } from "./actor";
import { Badge } from "./Badge";
import { GitLabAvatar } from "./Identity";
import { GitLabLineRange } from "./LineRange";
import { GitLabNote } from "./Note";
import { discussion } from "./states";
import { Age } from "./Timestamp";
import page from "./WorkPage.module.css";
import css from "@/integrations/gitlab/foundations/Colors.module.css";
import parts from "@/integrations/gitlab/foundations/SpacingAndShape.module.css";

/** Formatted text from the tool, with its headings below the heading of the section around it. */
export function Markdown({ text, level }: { text: string; level: 2 | 3 }) {
	return (
		<div className={cn(UNTRUSTED_MARKDOWN_PROSE, page.markdown)}>
			<UntrustedMarkdown headingLevel={level === 2 ? 3 : 4}>{text}</UntrustedMarkdown>
		</div>
	);
}

export function Comment({ comment, level }: { comment: WorkReply; level: 2 | 3 }) {
	const now = useNow();
	const { author, body, createdAt, url } = comment;
	return (
		<GitLabNote
			register="native"
			note={{
				author: noteActor(author),
				at: createdAt,
				age: timeAgo(createdAt, now),
				timeUrl: url,
				text: body,
				body: <Markdown text={body} level={level} />,
			}}
		/>
	);
}

function State({ thread }: { thread: WorkReviewThread }) {
	const { resolved, outdated, comments } = thread;
	const replies = comments.length - 1;
	if (resolved === undefined && outdated !== true && replies < 1) {
		return null;
	}
	return (
		<div className={css.rule}>
			<div className={css.row}>
				{resolved !== undefined && (
					<Badge value={resolved ? discussion.resolved : discussion.open} register="native" />
				)}
				{outdated === true && <span className={css.tag}>Outdated</span>}
				{replies > 0 && (
					<span className={cn(css.row, css.subtle)}>
						<GitLabCommentsIcon size={glSize.inline} />
						{formatNumber(replies)} {replies === 1 ? "reply" : "replies"}
					</span>
				)}
			</div>
		</div>
	);
}

/** The notes of one thread as they stand under a line of the diff. */
export function ThreadNotes({
	thread,
	level,
	id,
}: {
	thread: WorkReviewThread;
	level: 2 | 3;
	id?: string;
}) {
	return (
		<div id={id} tabIndex={id === undefined ? undefined : -1} className={page.lineThread}>
			{thread.comments.map((comment) => (
				<Comment key={comment.id} comment={comment} level={level} />
			))}
			<State thread={thread} />
		</div>
	);
}

function selection({ anchor }: WorkReviewThread) {
	if (!anchor) {
		return;
	}
	return {
		side: anchor.side === "LEFT" ? ("OLD" as const) : ("NEW" as const),
		startLine: anchor.startLine ?? anchor.line,
		endLine: anchor.line,
	};
}

/** A thread in the activity of the work. A thread on a line names its file and can open the diff. */
export function Thread({
	thread,
	level,
	inDiff,
}: {
	thread: WorkReviewThread;
	level: 2 | 3;
	/** The same thread under its line on the Changes tab. */
	inDiff?: { href: string; onOpen: (event: MouseEvent<HTMLAnchorElement>) => void };
}) {
	const at = use(ItemArrival);
	const arrived = at?.part === "COMMENT" && at.id === thread.id;
	const { anchor, comments, resolved } = thread;
	const [first] = comments;
	if (!first) {
		return null;
	}
	const range = selection(thread);
	const location = anchor && (
		<div dir="ltr" className={css.bar}>
			<DocCode />
			<bdi className={cn(css.strong, css.code)}>{anchor.path}</bdi>
			{range && <GitLabLineRange selection={range} />}
			{inDiff && (
				<a href={inDiff.href} onClick={inDiff.onOpen} className={cn(parts.link, page.end)}>
					View in changes
				</a>
			)}
		</div>
	);
	const notes: ReactNode = (
		<>
			{location}
			{comments.map((comment) => (
				<Comment key={comment.id} comment={comment} level={level} />
			))}
		</>
	);
	const author = noteActor(first.author);
	return (
		<li className={cn(css.panel, css.thread)}>
			<ArrivalTarget part="COMMENT" id={thread.id}>
				<>
					{resolved === true ? (
						<details className={css.disclosure} open={arrived || undefined}>
							<summary>
								<span className={css.inset}>
									<span className={css.pair}>
										<GitLabAvatar actor={author} />
										<bdi className={css.strong}>{author.name}</bdi>
									</span>
									<span>
										started a thread
										{anchor && (
											<>
												{" "}
												on <bdi className={css.code}>{anchor.path}</bdi>
											</>
										)}
									</span>
									<span className={css.subtle}>
										<Age at={first.createdAt} />
									</span>
								</span>
							</summary>
							{notes}
						</details>
					) : (
						notes
					)}
					<State thread={thread} />
				</>
			</ArrivalTarget>
		</li>
	);
}
