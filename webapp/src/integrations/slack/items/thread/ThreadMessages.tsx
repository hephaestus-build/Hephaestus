import type { GetWorkItemResponse, VisibleReference } from "@/api/types.gen";
import { useNow } from "@/hooks/use-now";
import { Timestamp } from "@/integrations/slack/components/Timestamp";
import { formatNumber } from "@/lib/numbers";
import { SlackFile } from "./File";
import { SlackMessage, SlackReactions } from "./Message";
import { threadAuthors } from "./thread-facts";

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
}: {
	discussion: Discussion;
	actors?: readonly VisibleReference[];
}) {
	const now = useNow();
	const messageAuthor = threadAuthors(actors);
	return (
		<div className="grid min-w-0 grid-cols-1 gap-1">
			{discussion.partial && (
				<p className="text-sm text-muted-foreground">This is part of the thread.</p>
			)}
			{discussion.messages.map(
				({ ts, sentAt, reply, edited, author, authorName, text, details, url }) => (
					<div key={ts} className={reply ? "ms-4 border-s" : undefined}>
						{reply && <span className="sr-only">Reply</span>}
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
									<span className="text-xs text-muted-foreground">
										As of <Timestamp time={details.observedAt} now={now} />
									</span>
								</div>
							)}
						</SlackMessage>
					</div>
				),
			)}
		</div>
	);
}
