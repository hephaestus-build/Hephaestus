import type { ActivityWork, VisibleReference } from "@/api/types.gen";
import { LinkedWorkAction } from "@/areas/work/items/LinkedWorkAction";
import { ItemContent } from "@/components/ui/item";
import { placeName, refText } from "@/integrations/items/ladder";
import { useArtwork, useWorkGlyph } from "@/integrations/registry";
import { isVisibleReference } from "@/lib/item-reference";
import { ActivityTimelineFrame, type ActivityTimelineFrameProps } from "./ActivityTimeline";
import { withReview, type TimelineEvent } from "./timeline-events";
import { WorkRowContent } from "./WorkRowContent";

export interface SourceActivity {
	reference: VisibleReference;
	itemId: string;
	hasLinkedWork: boolean;
	lastOccurredAt: Date;
	occurrences: readonly { kind: string; occurredAt: Date; actor?: VisibleReference }[];
	omitted: number;
	outcome?: ActivityWork["outcome"];
}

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
	const events: TimelineEvent[] = item.occurrences.map(({ kind, occurredAt, actor }) => {
		const activity = artwork?.activity?.(kind);
		return {
			at: occurredAt,
			icon: activity?.icon ?? glyph,
			label: activity?.label ?? "Activity",
			decisive: activity?.decisive ?? false,
			actor: isVisibleReference(actor) ? { reference: actor } : undefined,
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
			cutoff={omitted > 0 ? events.at(-1)?.at : undefined}
			title={
				<div className="flex min-w-0 items-start">
					<ItemContent>
						<WorkRowContent
							latestEvent={events[0]?.label}
							reference={reference}
							inPlace={inPlace || placeName(reference) === undefined}
							captions={[]}
						/>
					</ItemContent>
					<LinkedWorkAction
						item={{ itemId: item.itemId, hasLinkedWork: item.hasLinkedWork, work: { reference } }}
					/>
				</div>
			}
		/>
	);
}
