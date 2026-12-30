import type { GetWorkItemResponse, VisibleReference } from "@/api/types.gen";
import { formatDate, formatTime, formatDateTime } from "@/lib/dates";
import { address } from "@/lib/external-address";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank, hasText } from "@/lib/text";
import { SlackFile } from "./File";
import { SlackMessage, SlackReactions } from "./Message";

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
	const people = new Map(actors?.map((actor) => [actor.id, actor]));
	function messageAuthor(author: string, authorName?: string) {
		const actor = people.get(author);
		const name = firstNonBlank(authorName, actor?.title, actor?.nativeLabel, author);
		return {
			name: !hasText(name) || /^[UW][A-Z0-9]+$/u.test(name) ? "Someone" : name,
			photo: address(actor?.avatarUrl)?.href,
		};
	}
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
								author: messageAuthor(author, authorName),
								timeUrl: url,
								time: sentAt,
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
									<small className="text-muted-foreground">
										As of{" "}
										<time
											dateTime={details.observedAt.toISOString()}
											title={formatDateTime(details.observedAt)}
										>
											{formatDate(details.observedAt)}, {formatTime(details.observedAt)}
										</time>
									</small>
								</div>
							)}
						</SlackMessage>
					</div>
				),
			)}
		</div>
	);
}
