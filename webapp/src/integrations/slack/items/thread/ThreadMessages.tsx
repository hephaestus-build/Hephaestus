import type { GetWorkItemResponse } from "@/api/types.gen";
import { formatDateTime } from "@/lib/dates";
import { formatNumber } from "@/lib/numbers";
import { SlackFile } from "./File";
import { SlackMessage, SlackReactions } from "./Message";

type Discussion = NonNullable<GetWorkItemResponse["discussion"]>;

export function ThreadMessages({ discussion }: { discussion: Discussion }) {
	return (
		<div className="grid min-w-0 grid-cols-1 gap-1">
			{discussion.partial && (
				<p className="text-sm text-muted-foreground">This is part of the thread.</p>
			)}
			{discussion.messages.map(({ ts, sentAt, reply, edited, author, text, details }) => (
				<div key={ts} className={reply ? "ms-4 border-s" : undefined}>
					{reply && <span className="sr-only">Reply</span>}
					<SlackMessage
						message={{
							state: edited ? "edited" : "sent",
							author: { name: author },
							time: formatDateTime(sentAt),
							text,
						}}
					>
						{details && (
							<div className="mt-1 grid min-w-0 grid-cols-1 gap-1 wrap-anywhere">
								<SlackReactions
									register="compact"
									items={Object.entries(details.reactions).map(([name, count]) => ({
										emoji: { name, symbol: `:${name}:` },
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
									<time dateTime={details.observedAt.toISOString()}>
										{formatDateTime(details.observedAt)}
									</time>
								</small>
							</div>
						)}
					</SlackMessage>
				</div>
			))}
		</div>
	);
}
