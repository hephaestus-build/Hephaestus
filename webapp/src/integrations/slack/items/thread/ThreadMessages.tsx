import { cn } from "cn";
import { Fragment, use, type ReactElement } from "react";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { useNow } from "@/hooks/use-now";
import { FindingTarget } from "@/integrations/citations/FindingTarget";
import { ArrivalTarget, ItemArrival, ItemPartLink } from "@/integrations/items/ArrivalTarget";
import type { EarlierReplies } from "@/integrations/items/EarlierMessages";
import { formatNumber } from "@/lib/numbers";
import { SlackFile } from "./File";
import { replyCount, SlackMessage, SlackReactions } from "./Message";
import { authorOf, type ShownThread } from "./thread-facts";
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

export function ThreadMessages({
	thread: { messages, incomplete, hasEarlier },
	earlier,
	review,
}: {
	thread: ShownThread;
	/** Loads the replies between the first message and the newest ones. */
	earlier?: EarlierReplies;
	/** Evidence for one message opened apart from its thread. */
	review?: ReactElement;
}) {
	const now = useNow();
	const partLink = use(ItemPartLink);
	const arrival = use(ItemArrival);
	const replies = messages.filter((message) => message.reply).length;
	const older = earlier && (
		<div className="px-4 py-2 empty:hidden">
			<LoadMore
				{...earlier}
				items="earlier replies"
				// A link to a message loads the thread back to it.
				loadOnPress={arrival?.part !== "MESSAGE" || messages.some(({ id }) => id === arrival.id)}
			/>
		</div>
	);
	return (
		<section
			aria-label="Thread messages"
			className={cn(s.root, s.surface, v.thread, "grid min-w-0 grid-cols-1 rounded-lg border py-2")}
		>
			{review && <div hidden>{review}</div>}
			{incomplete && (
				<p className={cn(s.meta, v.divider)}>
					Partial thread ·{" "}
					{messages.length === 1
						? "1 message shown"
						: `${formatNumber(messages.length)} messages shown`}
				</p>
			)}
			{messages[0]?.reply !== false && older}
			{messages.map((message) => {
				const { id, sentAt, reply, edited, text, extras, url } = message;
				return (
					<Fragment key={id}>
						{reply && <span className="sr-only">Reply</span>}
						<ArrivalTarget part="MESSAGE" id={id}>
							<SlackMessage
								message={{
									state: edited ? "edited" : "sent",
									author: authorOf(message),
									timeUrl: url,
									timeLink: partLink?.(`message:${id}`),
									time: sentAt,
									now,
									text,
								}}
							>
								{extras && (
									<div className="mt-1 grid min-w-0 grid-cols-1 gap-1 wrap-anywhere">
										<SlackReactions
											register="compact"
											items={Object.entries(extras.reactions).map(([name, count]) => ({
												emoji: { name, symbol: reactions.get(name) ?? `:${name}:` },
												count,
											}))}
										/>
										{extras.files.map(({ name, type, bytes }, index) => (
											<SlackFile
												key={index}
												register="compact"
												item={{
													kind: "file",
													name: name ?? "Attachment",
													type,
													size: bytes === 1 ? "1 byte" : `${formatNumber(bytes)} bytes`,
												}}
											/>
										))}
									</div>
								)}
							</SlackMessage>
						</ArrivalTarget>
						<FindingTarget messageTs={id} text={text} />
						{/* Slack counts the replies under the first message. Part of a thread proves no count. */}
						{!reply && !incomplete && !hasEarlier && replies > 0 && (
							<div className={cn(s.meta, v.divider)}>
								{replyCount(replies)}
								<span className={s.rule} />
							</div>
						)}
						{!reply && older}
					</Fragment>
				);
			})}
		</section>
	);
}
