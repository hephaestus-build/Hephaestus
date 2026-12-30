import { cn } from "cn";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import type { NativeSourceProps } from "@/integrations/define-integration";
import { describeRef, emptyScope } from "@/integrations/items/ladder";
import { workListLinks } from "@/integrations/items/work-list-links";
import { Document } from "@/integrations/outline/foundations/glyphs";
import { iconSize } from "@/integrations/outline/foundations/tokens";
import { isAvailableReference } from "@/lib/item-reference";
import { firstNonBlank } from "@/lib/text";
import { Badge } from "./Badge";
import { Timestamp } from "./Timestamp";
import { Face } from "./WorkContent";
import styles from "@/integrations/outline/foundations/Colors.module.css";

export type SourceSummaryProps = Omit<NativeSourceProps, "viewer">;

/** A document in a list, on a card or in a sentence: its title, its collection, and who edited it last. */
export function SourceSummary(props: SourceSummaryProps) {
	const { listed, reference, activity, size, link, hidePlace, aside } = props;
	const links = workListLinks(listed, props);
	const now = useNow();
	const { place, state } = reference;
	const title = describeRef(reference, "named", emptyScope).label;
	const mark = <Document size={iconSize.metadata} aria-label={reference.noun.one} />;
	const surface = cn(styles.surface, styles.plain);
	if (size === "reference") {
		return (
			<InlineLink
				render={link}
				tone="inherit"
				className="inline-flex max-w-full min-w-0 align-middle"
			>
				<span
					data-register="compact"
					className={cn(surface, "inline-flex min-w-0 items-center gap-1.5")}
				>
					{mark}
					<bdi className="truncate">{title}</bdi>
				</span>
			</InlineLink>
		);
	}
	const collection =
		hidePlace !== true && isAvailableReference(place) && place.kind === "docs.collection"
			? firstNonBlank(place.title, place.nativeLabel, place.path)
			: undefined;
	const editor = isAvailableReference(activity?.lastEditor) ? activity.lastEditor : undefined;
	const times = activity?.occurrences.map(({ occurredAt }) => occurredAt.getTime()) ?? [];
	const last = listed?.lastEventAt ?? (times.length > 0 ? new Date(Math.max(...times)) : undefined);
	return (
		<div
			data-register="compact"
			className={cn(surface, size === "card" && "rounded-lg border p-1")}
		>
			<div className="grid grid-cols-[auto_minmax(0,1fr)] items-start gap-x-2 gap-y-1 px-2 py-2.5">
				<span className="inline-flex pt-0.5">{mark}</span>
				<div className="grid min-w-0 gap-1">
					<div className="flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1">
						<InlineLink render={link} tone="inherit" className="wrap-anywhere">
							<b>
								<bdi>{title}</bdi>
							</b>
						</InlineLink>
						{state?.code === "DRAFT" && <Badge>{state.name}</Badge>}
					</div>
					<div className={styles.meta}>
						{collection !== undefined && (
							<InlineLink render={links.place} tone="inherit">
								<bdi>{collection}</bdi>
							</InlineLink>
						)}
						{links.author && <span>by {links.author}</span>}
						{editor && (
							<span className={styles.row}>
								<span className="sr-only">Last edited by </span>
								<Face person={editor} />
							</span>
						)}
						{props.hideTime !== true && last && (
							<span>
								Active <Timestamp at={last} now={now} />
							</span>
						)}
					</div>
					{aside != null && <div className={styles.meta}>{aside}</div>}
				</div>
			</div>
		</div>
	);
}
