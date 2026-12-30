import { cn } from "cn";
import type { VisibleReference, WorkDiscussion } from "@/api/types.gen";
import { useNow } from "@/hooks/use-now";
import type { ItemParts } from "@/integrations/define-integration";
import { describeRef, emptyScope } from "@/integrations/items/ladder";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { messageState } from "@/integrations/slack/components/states";
import { Timestamp } from "@/integrations/slack/components/Timestamp";
import { Thread } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import { isAvailableReference } from "@/lib/item-reference";
import type { ChannelInfo } from "./Channel";
import { ChannelName } from "./ChannelName";
import { replyCount } from "./Message";
import { ThreadFacts } from "./ThreadFacts";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface ThreadPageProps extends ItemParts {
	thread: WorkDiscussion;
	actors?: readonly VisibleReference[];
	channel?: ChannelInfo;
}

/**
 * A thread as Slack opens it: "Thread" and its channel above, the first message, the reply
 * count, then the replies. The facts stand beside it from 1024 px on a page, and below it in a drawer.
 */
export function ThreadPage({
	reference,
	level,
	density,
	asOf,
	review,
	links,
	history,
	discussion,
	open,
	thread,
	actors,
	channel,
}: ThreadPageProps) {
	const now = useNow();
	const Heading = level === 2 ? "h1" : "h2";
	const replies = thread.messages.filter((message) => message.reply).length;
	const place = isAvailableReference(reference.place) ? reference.place : undefined;
	return (
		<article className="grid min-w-0 gap-6">
			<header className={cn(s.root, "grid min-w-0 gap-2")}>
				<div className={s.row}>
					<span className={s.row}>
						<Thread size={icon.heading} />
						<b>{messageState.thread.label}</b>
					</span>
					{channel && (
						<ProviderLink href={place?.url}>
							<ChannelName channel={channel} register="compact" />
						</ProviderLink>
					)}
				</div>
				<Heading
					className={cn(
						"font-black text-balance wrap-anywhere",
						level === 2 ? "text-2xl" : "text-xl",
					)}
					dir="auto"
				>
					{describeRef(reference, "named", emptyScope).label}
				</Heading>
				<div className={s.meta}>
					{!thread.partial && <span>{replyCount(replies)}</span>}
					<span>
						As of <Timestamp time={asOf} now={now} />
					</span>
					{open}
				</div>
			</header>
			<div
				className={cn(
					"grid min-w-0 items-start gap-6",
					density === "page" && "lg:grid-cols-[minmax(0,1fr)_16rem]",
				)}
			>
				<div className="grid min-w-0 gap-6">
					{review}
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
