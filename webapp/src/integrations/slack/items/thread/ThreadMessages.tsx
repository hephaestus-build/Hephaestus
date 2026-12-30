import { cn } from "cn";
import { Fragment } from "react";
import type { GetWorkItemResponse, VisibleReference } from "@/api/types.gen";
import { useNow } from "@/hooks/use-now";
import { FindingTarget } from "@/integrations/citations/FindingTarget";
import { ArrivalTarget } from "@/integrations/items/ArrivalTarget";
import { formatNumber } from "@/lib/numbers";
import { SlackFile } from "./File";
import { replyCount, SlackMessage, SlackReactions } from "./Message";
import { threadAuthors } from "./thread-facts";
import v from "./conversation.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

// Keep the shortcode when a workspace uses a custom emoji.
const reactions = new Map([
	["eyes", "👀"],
	["+1", "👍"],
	["thumbsup", "👍"],
	["-1", "👎"],
	["thumbsdown", "👎"],
	["heart", "❤️"],
	["white_check_mark", "✅"],
	["tada", "🎉"],
	["rocket", "🚀"],
	["pray", "🙏"],
]);

type Discussion = NonNullable<GetWorkItemResponse["discussion"]>;

export function ThreadMessages({
	discussion,
	actors,
	targets = true,
}: {
	discussion: Discussion;
	actors?: readonly VisibleReference[];
	/** Off for one message shown apart from its thread. Only the thread itself takes a finding. */
	targets?: boolean;
}) {
	const now = useNow();
	const messageAuthor = threadAuthors(actors);
	const first = discussion.messages.find(
		(message) => !message.reply && message.ts === discussion.threadTs,
	);
	const replies = discussion.messages.filter((message) => message.reply).length;
	return (
		<section
			aria-label="Thread messages"
			className={cn(s.root, s.surface, v.thread, "grid min-w-0 grid-cols-1 rounded-lg border py-2")}
		>
			{discussion.partial && (
				<p className={cn(s.meta, v.divider)}>
					Partial thread ·{" "}
					{discussion.messages.length === 1
						? "1 message shown"
						: `${formatNumber(discussion.messages.length)} messages shown`}
				</p>
			)}
			{discussion.messages.map(
				({ ts, sentAt, reply, edited, author, authorName, text, details, url }) => (
					<Fragment key={ts}>
						{reply && <span className="sr-only">Reply</span>}
						{/* One message apart from its thread is the whole view. Nothing arrives inside it. */}
						<ArrivalTarget part="MESSAGE" id={targets ? ts : ""}>
							<SlackMessage
								message={{
									state: edited ? "edited" : "sent",
									author: messageAuthor({ author, authorName }),
									timeUrl: url,
									time: sentAt,
									now,
									text,
								}}
							>
								{details && (
									<div className="mt-1 grid min-w-0 grid-cols-1 gap-1 wrap-anywhere">
										<SlackReactions
											register="compact"
											items={Object.entries(details.reactions).map(([name, count]) => ({
												emoji: { name, symbol: reactions.get(name) ?? `:${name}:` },
												count,
											}))}
										/>
										{details.files.map(({ type, bytes }, index) => (
											<SlackFile
												key={index}
												register="compact"
												item={{
													kind: "file",
													name: "Attachment",
													type,
													size: bytes === 1 ? "1 byte" : `${formatNumber(bytes)} bytes`,
												}}
											/>
										))}
									</div>
								)}
							</SlackMessage>
						</ArrivalTarget>
						{targets && <FindingTarget messageTs={ts} text={text} />}
						{/* Slack counts the replies under the first message. Part of a thread proves no count. */}
						{ts === first?.ts && !discussion.partial && replies > 0 && (
							<div className={cn(s.meta, v.divider)}>
								{replyCount(replies)}
								<span className={s.rule} />
							</div>
						)}
					</Fragment>
				),
			)}
		</section>
	);
}
