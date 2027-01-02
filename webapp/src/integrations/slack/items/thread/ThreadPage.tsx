import { cn } from "cn";
import type { SlackThread } from "@/api/types.gen";
import type { ItemParts } from "@/domain/integrations/contract/define-integration";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { messageState } from "@/integrations/slack/components/states";
import { Thread } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import { firstNonBlank, hasText } from "@/lib/text";
import type { ChannelInfo } from "./Channel";
import { ChannelName } from "./ChannelName";
import { openingOf } from "./thread-facts";
import { ThreadFacts } from "./ThreadFacts";
import { ThreadMessages } from "./ThreadMessages";
import { WholeThread } from "./WholeThread";
import layout from "@/domain/items/item-page.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export interface ThreadPageProps extends ItemParts {
	thread: SlackThread;
	itemId: string;
	channel?: ChannelInfo;
}

/** A Slack thread starts with the original message and its replies. The details list the participants. */
export function ThreadPage({
	reference,
	level,
	review,
	links,
	open,
	thread,
	itemId,
	channel,
}: ThreadPageProps) {
	const Heading = level === 2 ? "h1" : "h2";
	const opening = openingOf(thread)?.text ?? "";
	const title =
		hasText(reference.title) && opening.startsWith(reference.title)
			? reference.title
			: firstNonBlank(opening.split("\n", 1)[0]);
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
			<WholeThread thread={thread} itemId={itemId}>
				{(shown, earlier) => (
					<div className={layout.columns}>
						<div className={layout.review}>{review}</div>
						<div className={cn(layout.content, "min-w-0")}>
							<ThreadMessages thread={shown} earlier={earlier} />
						</div>
						<aside aria-label="Thread details" className="grid min-w-0 gap-6">
							<ThreadFacts thread={shown} channel={channel} />
							{links}
						</aside>
					</div>
				)}
			</WholeThread>
		</article>
	);
}
