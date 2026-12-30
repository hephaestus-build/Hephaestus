import type { SourceActivity as StoredActivity } from "@/api/types.gen";
import { LinkedWorkAction } from "@/areas/work/items/LinkedWorkAction";
import { ItemContent } from "@/components/ui/item";
import { placeName, refText } from "@/integrations/items/ladder";
import { count } from "@/integrations/items/phrasing";
import { useArtwork, useWorkGlyph } from "@/integrations/registry";
import { ActivityItemFacts } from "./ActivityItemFacts";
import { ActivityTimelineFrame, type ActivityTimelineFrameProps } from "./ActivityTimeline";
import { hasActivityName, withReview, type TimelineEvent } from "./timeline-events";
import { WorkRowContent } from "./WorkRowContent";

export type SourceActivity = StoredActivity & { lastOccurredAt: Date };

type SourceActivityRowProps = Pick<
	ActivityTimelineFrameProps,
	"columns" | "today" | "workspaceSlug"
> & {
	item: SourceActivity;
	inPlace: boolean;
};

export function SourceActivityRow({ item, inPlace, ...frame }: SourceActivityRowProps) {
	const { reference, lastOccurredAt, omitted } = item;
	const artwork = useArtwork(reference.origin.provider);
	const glyph = useWorkGlyph(reference.kind, reference.origin.provider);
	const totals =
		omitted > 0
			? item.actions.flatMap(({ kind, count: amount }) => {
					const activity = artwork?.activity?.(kind);
					return activity && amount > 0
						? [<span key={kind}>{count(amount, activity.noun)}</span>]
						: [];
				})
			: [];
	const events: TimelineEvent[] = item.occurrences.map(({ kind, occurredAt, actor }) => {
		const activity = artwork?.activity?.(kind);
		return {
			at: occurredAt,
			icon: activity?.icon ?? glyph,
			label: activity?.label ?? "Activity",
			decisive: activity?.decisive ?? false,
			actor: hasActivityName(actor) ? { reference: actor } : undefined,
		};
	});
	return (
		<ActivityTimelineFrame
			{...frame}
			name={refText(reference, "named")}
			detailsId={item.hasLinkedWork ? undefined : item.itemId}
			lastOccurredAt={lastOccurredAt}
			events={withReview(events, item.outcome)}
			omitted={omitted}
			totals={
				totals.length > 0 && (
					<div className="flex flex-wrap gap-x-3 gap-y-1 text-xs">
						<span className="font-medium">Period totals</span>
						{totals}
					</div>
				)
			}
			cutoff={omitted > 0 ? events.at(-1)?.at : undefined}
			title={
				<div className="flex min-w-0 items-start">
					<ItemContent>
						<WorkRowContent
							itemId={item.itemId}
							latestEvent={events[0]?.label}
							work={{
								reference,
								author: hasActivityName(item.author) ? { reference: item.author } : undefined,
							}}
							inPlace={inPlace || placeName(reference) === undefined}
							captions={[]}
						/>
						<div className="ps-5 empty:hidden">
							<ActivityItemFacts item={item} />
						</div>
					</ItemContent>
					<LinkedWorkAction
						item={{ itemId: item.itemId, hasLinkedWork: item.hasLinkedWork, work: { reference } }}
					/>
				</div>
			}
		/>
	);
}
