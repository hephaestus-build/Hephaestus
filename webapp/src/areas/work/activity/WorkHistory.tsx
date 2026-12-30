import { HistoryIcon } from "lucide-react";
import type { VisibleReference } from "@/api/types.gen";
import { useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import { ACTIVITY_KINDS } from "@/areas/work/activity/activity-kind-defs";
import { activityEvent } from "@/areas/work/activity/timeline-events";
import {
	Timeline,
	TimelineItem,
	TimelineTitle,
	TimelineTime,
	TimelineDescription,
	TimelineMarker,
	TimelineConnector,
} from "@/components/ui/timeline";
import { ItemReference, ItemScope } from "@/integrations/items/ItemReference";
import { count } from "@/integrations/items/phrasing";
import { formatDateTime } from "@/lib/dates";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";

interface HistoryEntry {
	kind: string;
	occurredAt: Date;
	actor?: VisibleReference;
	text?: string;
}

export function WorkHistory({
	provider,
	events,
	omitted = 0,
}: {
	provider: string;
	events: readonly HistoryEntry[];
	omitted?: number;
}) {
	const grammar = useActivityGrammar(provider);
	if (events.length === 0) {
		return null;
	}
	const actors = events.flatMap(({ actor }) => (isAvailableReference(actor) ? [actor] : []));
	return (
		<div data-agent-hidden className="grid gap-3">
			<ItemScope items={actors}>
				<Timeline aria-label="Work history">
					{events.map(({ kind, occurredAt, actor, text }, index) => {
						const code = ACTIVITY_KINDS.find((candidate) => candidate === kind);
						const event = code
							? activityEvent(code, occurredAt, undefined, grammar)
							: grammar.artwork?.activity?.(kind);
						const Icon = event?.icon ?? HistoryIcon;
						const stamp = occurredAt.toISOString();
						return (
							<TimelineItem key={`${stamp}-${kind}-${index}`}>
								<TimelineMarker variant="icon">
									<Icon aria-hidden className={event && "ink" in event ? event.ink : undefined} />
								</TimelineMarker>
								<TimelineConnector />
								<TimelineTitle>
									{event?.label ?? "Activity"}
									{isAvailableReference(actor) && (
										<>
											{" "}
											· <ItemReference to={actor} level="named" quiet interactive={false} />
										</>
									)}
								</TimelineTitle>
								<TimelineTime dateTime={stamp}>{formatDateTime(occurredAt)}</TimelineTime>
								{hasText(text) && (
									<TimelineDescription>
										<span className="wrap-anywhere whitespace-pre-wrap">{text}</span>
									</TimelineDescription>
								)}
							</TimelineItem>
						);
					})}
				</Timeline>
			</ItemScope>
			{omitted > 0 && (
				<p className="text-sm text-muted-foreground">
					{count(omitted, { one: "earlier event", many: "earlier events" })} omitted
				</p>
			)}
		</div>
	);
}
