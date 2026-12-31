import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import type { NativeSourceProps } from "@/integrations/define-integration";
import { describeRef, emptyScope } from "@/integrations/items/ladder";
import { workListLinks } from "@/integrations/items/work-list-links";
import { channelOf } from "@/integrations/slack/artwork";
import { Thread } from "@/integrations/slack/foundations/glyphs";
import { icon } from "@/integrations/slack/foundations/metrics";
import { ChannelName } from "@/integrations/slack/items/thread/ChannelName";
import { Timestamp } from "./Timestamp";
import s from "@/integrations/slack/foundations/Colors.module.css";

export type SourceSummaryProps = Omit<NativeSourceProps, "viewer">;

/** A thread in a list, on a card or in a sentence: its channel, who started it and how it starts. */
export function SourceSummary(props: SourceSummaryProps) {
	const { listed, reference, size, link, hidePlace, aside } = props;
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
	const last = listed?.lastEventAt;
	return (
		<div className={s.root}>
			<div className="grid grid-cols-[auto_minmax(0,1fr)] items-start gap-x-2 gap-y-1 px-2 py-2.5">
				<span className="inline-flex pt-0.5">{mark}</span>
				<div className="grid min-w-0 gap-1">
					{(channel ?? links.author) && (
						<div className={s.meta}>
							{channel && (
								<InlineLink render={links.place} tone="inherit">
									<ChannelName channel={channel} register="compact" />
								</InlineLink>
							)}
							{links.author}
						</div>
					)}
					<div className="line-clamp-2 wrap-anywhere">
						<InlineLink render={link} tone="inherit">
							<bdi>{words}</bdi>
						</InlineLink>
					</div>
					{props.hideTime !== true && last && (
						<div className={s.meta}>
							<span>
								Active <Timestamp time={last} now={now} />
							</span>
						</div>
					)}
					{aside != null && <div className={cn(s.meta, "text-xs")}>{aside}</div>}
				</div>
			</div>
		</div>
	);
}
