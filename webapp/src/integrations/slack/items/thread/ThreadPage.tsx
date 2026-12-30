import { cn } from "cn";
import type { VisibleReference, WorkDiscussion } from "@/api/types.gen";
import type { ItemParts } from "@/integrations/define-integration";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { messageState } from "@/integrations/slack/components/states";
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
 * A thread as Slack opens it: "Thread" and its channel as the title, the first message, the reply
 * count, then the replies. A thread has no title of its own. The facts stand beside it from 1024 px on a page, and below it in a drawer.
 */
export function ThreadPage({
	reference,
	level,
	density,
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
	const place = isAvailableReference(reference.place) ? reference.place : undefined;
	return (
		<article className="grid min-w-0 gap-6">
			<header className={cn(s.root, "grid min-w-0 gap-1")}>
				<Heading
					className={cn(s.row, "font-black wrap-anywhere", level === 2 ? "text-xl" : "text-lg")}
				>
					<span className={s.row}>
						<Thread size={icon.heading} />
						{messageState.thread.label}
					</span>
					{channel && (
						<>
							<span aria-hidden>·</span>
							<ProviderLink href={place?.url}>
								<ChannelName channel={channel} register="compact" />
							</ProviderLink>
						</>
					)}
				</Heading>
				{(!thread.partial || open) && (
					<div className={s.meta}>
						{!thread.partial && <span>{replyCount(replies)}</span>}
						{open}
					</div>
				)}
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
