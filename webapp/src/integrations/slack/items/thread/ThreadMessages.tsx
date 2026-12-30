import { cn } from "cn";
import { Fragment, use, type ReactElement } from "react";
import type { GetWorkItemResponse, VisibleReference } from "@/api/types.gen";
import { useNow } from "@/hooks/use-now";
import { FindingTarget } from "@/integrations/citations/FindingTarget";
import { ArrivalTarget, ItemPartLink } from "@/integrations/items/ArrivalTarget";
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
	review,
}: {
	discussion: Discussion;
	actors?: readonly VisibleReference[];
	/** Evidence for one message opened apart from its thread. */
	review?: ReactElement;
}) {
	const now = useNow();
	const partLink = use(ItemPartLink);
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
			{review && <div hidden>{review}</div>}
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
						<ArrivalTarget part="MESSAGE" id={ts}>
							<SlackMessage
								message={{
									state: edited ? "edited" : "sent",
									author: messageAuthor({ author, authorName }),
									timeUrl: url,
									timeLink: ts.trim() === "" ? undefined : partLink?.(`message:${ts}`),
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
						<FindingTarget messageTs={ts} text={text} />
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
