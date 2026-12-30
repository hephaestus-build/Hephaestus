import { cn } from "cn";
import type { VisibleReference, WorkDiscussion } from "@/api/types.gen";
import type { ItemParts } from "@/integrations/define-integration";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { messageState } from "@/integrations/slack/components/states";
import { Thread } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank } from "@/lib/text";
import type { ChannelInfo } from "./Channel";
import { ChannelName } from "./ChannelName";
import { replyCount } from "./Message";
import { ThreadFacts } from "./ThreadFacts";
import layout from "@/integrations/items/item-page.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface ThreadPageProps extends ItemParts {
	thread: WorkDiscussion;
	actors?: readonly VisibleReference[];
	channel?: ChannelInfo;
}

/** A Slack thread starts with the original message and its replies. The details list the participants. */
export function ThreadPage({
	reference,
	level,
	review,
	links,
	history,
	discussion,
	open,
	thread,
	actors,
	channel,
}: ThreadPageProps) {
	const Heading = level === 2 ? "h1" : "h2";
	const replies = thread.messages.filter((message) => message.reply).length;
	const first = thread.messages.find((message) => !message.reply && message.ts === thread.threadTs);
	const title = firstNonBlank(reference.title, first?.text.split("\n", 1)[0]);
	const place = isAvailableReference(reference.place) ? reference.place : undefined;
	return (
		<article className={cn(layout.page, "grid min-w-0 gap-6")}>
			<header className={cn(s.root, "grid min-w-0 gap-1")}>
				<div className={s.meta}>
					<span className={s.row}>
						<Thread size={icon.heading} />
						{title !== undefined && messageState.thread.label}
					</span>
					{channel && (
						<ProviderLink href={place?.url}>
							<ChannelName channel={channel} register="compact" />
						</ProviderLink>
					)}
					{!thread.partial && <span>{replyCount(replies)}</span>}
					{open}
				</div>
				<Heading
					className={cn(
						"line-clamp-2 font-black wrap-anywhere",
						level === 2 ? "text-xl" : "text-lg",
					)}
				>
					{title ?? messageState.thread.label}
				</Heading>
			</header>
			<div className={layout.columns}>
				<div className={layout.review}>{review}</div>
				<div className={cn(layout.content, "grid min-w-0 gap-6")}>
					{discussion}
					{history}
				</div>
				<aside aria-label="Thread details" className="grid min-w-0 gap-6">
					<ThreadFacts discussion={thread} actors={actors} channel={channel} />
					{links}
				</aside>
			</div>
		</article>
	);
}
