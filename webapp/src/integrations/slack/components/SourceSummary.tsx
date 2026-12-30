import { cn } from "cn";
import type { VisibleReference } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import type { NativeSourceProps } from "@/integrations/define-integration";
import { describeRef, emptyScope } from "@/integrations/items/ladder";
import { workListLinks } from "@/integrations/items/work-list-links";
import { channelOf } from "@/integrations/slack/artwork";
import { Thread } from "@/integrations/slack/foundations/glyphs";
import { icon, portrait } from "@/integrations/slack/foundations/metrics";
import { ChannelName } from "@/integrations/slack/items/thread/ChannelName";
import { replyCount } from "@/integrations/slack/items/thread/Message";
import type { Person } from "@/integrations/slack/items/thread/Person";
import { unknownAccount } from "@/integrations/slack/items/thread/thread-facts";
import { address } from "@/lib/external-address";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank } from "@/lib/text";
import { Avatar } from "./Avatar";
import { Timestamp } from "./Timestamp";
import s from "@/integrations/slack/foundations/Colors.module.css";

export type SourceSummaryProps = Omit<NativeSourceProps, "viewer">;

function person(actor: VisibleReference): Person {
	const name = isAvailableReference(actor)
		? firstNonBlank(actor.title, actor.nativeLabel)
		: undefined;
	return name === undefined ? unknownAccount : { name, photo: address(actor.avatarUrl)?.href };
}

/** A thread in a list, on a card or in a sentence: its channel, how it starts, and who answered. */
export function SourceSummary(props: SourceSummaryProps) {
	const { listed, reference, activity, size, link, hidePlace, aside } = props;
	const links = workListLinks(listed, props);
	const now = useNow();
	const channel = hidePlace === true ? undefined : channelOf(reference.place);
	const words = describeRef(reference, "named", emptyScope).label;
	const mark = <Thread size={icon.standard} aria-label={reference.noun.one} className="shrink-0" />;
	if (size === "reference") {
		return (
			<InlineLink
				render={link}
				tone="inherit"
				className="inline-flex max-w-full min-w-0 align-middle"
			>
				<span className={cn(s.root, "inline-flex min-w-0 items-center gap-1.5")}>
					{mark}
					{channel && <ChannelName channel={channel} register="compact" />}
					<bdi className="truncate">{words}</bdi>
				</span>
			</InlineLink>
		);
	}
	const author = activity?.author && person(activity.author);
	const people = (activity?.participants ?? []).map(person);
	const known = people.filter((one) => one.unknown !== true);
	const times = activity?.occurrences.map(({ occurredAt }) => occurredAt.getTime()) ?? [];
	const last = listed?.lastEventAt ?? (times.length > 0 ? new Date(Math.max(...times)) : undefined);
	return (
		<div className={cn(s.root, size === "card" && "rounded-lg border p-1")}>
			<div className="grid grid-cols-[auto_minmax(0,1fr)] items-start gap-x-2 gap-y-1 px-2 py-2.5">
				<span className="inline-flex pt-0.5">{mark}</span>
				<div className="grid min-w-0 gap-1">
					{(channel ?? author ?? links.author) && (
						<div className={s.meta}>
							{channel && (
								<InlineLink render={links.place} tone="inherit">
									<ChannelName channel={channel} register="compact" />
								</InlineLink>
							)}
							{links.author}
							{author && <bdi>{author.name}</bdi>}
						</div>
					)}
					<div className="line-clamp-2 wrap-anywhere">
						<InlineLink render={link} tone="inherit">
							<bdi>{words}</bdi>
						</InlineLink>
					</div>
					<div className={s.meta}>
						{known.length > 0 && (
							<span className="inline-flex items-center gap-1">
								<span className="sr-only">In this thread</span>
								{known.slice(0, 5).map((one, index) => (
									<span key={index} title={one.name}>
										<Avatar person={one} size={portrait.reply} />
										<span className="sr-only">{one.name}</span>
									</span>
								))}
							</span>
						)}
						{activity?.replyCount !== undefined && <span>{replyCount(activity.replyCount)}</span>}
						{props.hideTime !== true && last && (
							<span>
								Active <Timestamp time={last} now={now} />
							</span>
						)}
					</div>
					{aside != null && <div className={cn(s.meta, "text-xs")}>{aside}</div>}
				</div>
			</div>
		</div>
	);
}
