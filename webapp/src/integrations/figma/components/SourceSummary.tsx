import { cn } from "cn";
import type { SourceActivity } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { useNow } from "@/hooks/use-now";
import type { NativeWorkProps } from "@/integrations/define-integration";
import { symbolFor } from "@/integrations/figma/artwork";
import { SymbolIcon } from "@/integrations/figma/foundations/glyphs";
import { describeRef, emptyScope } from "@/integrations/items/ladder";
import { isAvailableReference } from "@/lib/item-reference";
import { formatNumber } from "@/lib/numbers";
import { firstNonBlank } from "@/lib/text";
import { Timestamp } from "./Timestamp";
import styles from "@/integrations/figma/foundations/tokens.module.css";

// The shared file will export this shape as `NativeSourceProps`.
export type SourceSummaryProps = Omit<NativeWorkProps, "item"> & { activity?: SourceActivity };

/** A board in a list, on a card or in a sentence: its name, its project, and how many notes it has. */
export function SourceSummary({
	reference,
	activity,
	size,
	link,
	hidePlace,
	aside,
}: SourceSummaryProps) {
	const now = useNow();
	const { place, kind } = reference;
	const title = describeRef(reference, "named", emptyScope).label;
	const mark = (
		<SymbolIcon name={symbolFor(kind) ?? "jam"} size={16} aria-label={reference.noun.one} />
	);
	if (size === "reference") {
		return (
			<InlineLink
				render={link}
				tone="inherit"
				className="inline-flex max-w-full min-w-0 align-middle"
			>
				<span className={cn(styles.root, "inline-flex min-w-0 items-center gap-1.5")}>
					{mark}
					<bdi className="truncate">{title}</bdi>
				</span>
			</InlineLink>
		);
	}
	const project =
		hidePlace !== true && isAvailableReference(place)
			? firstNonBlank(place.path, place.title, place.nativeLabel)
			: undefined;
	const author = isAvailableReference(activity?.author)
		? firstNonBlank(activity.author.title, activity.author.nativeLabel)
		: undefined;
	const notes = activity?.stickyCount;
	const times = activity?.occurrences.map(({ occurredAt }) => occurredAt.getTime()) ?? [];
	const last = times.length > 0 ? new Date(Math.max(...times)) : undefined;
	return (
		<div className={cn(styles.root, size === "card" && "rounded-lg border p-1")}>
			<div className="grid grid-cols-[auto_minmax(0,1fr)] items-start gap-x-2 gap-y-1 px-2 py-2.5">
				<span className="inline-flex pt-0.5">{mark}</span>
				<div className="grid min-w-0 gap-1">
					<InlineLink render={link} tone="inherit" className="wrap-anywhere">
						<b>
							<bdi>{title}</bdi>
						</b>
					</InlineLink>
					<div
						className={cn(
							styles.muted,
							"flex min-w-0 flex-wrap items-center gap-x-2 gap-y-1 text-xs",
						)}
					>
						{project !== undefined && <bdi>{project}</bdi>}
						{notes !== undefined && (
							<span>{notes === 1 ? "1 sticky note" : `${formatNumber(notes)} sticky notes`}</span>
						)}
						{author !== undefined && <bdi>{author}</bdi>}
						{last && (
							<span>
								Active <Timestamp at={last} now={now} />
							</span>
						)}
					</div>
					{aside != null && <div className={cn(styles.muted, "text-xs")}>{aside}</div>}
				</div>
			</div>
		</div>
	);
}
