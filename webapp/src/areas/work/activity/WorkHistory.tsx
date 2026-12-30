import { HistoryIcon } from "lucide-react";
import { Suspense, type ReactElement } from "react";
import type { SourceOccurrence } from "@/api/types.gen";
import { useActivityGrammar } from "@/areas/work/activity/activity-grammar";
import { ACTIVITY_KINDS } from "@/areas/work/activity/activity-kind-defs";
import { activityEvent, hasActivityName } from "@/areas/work/activity/timeline-events";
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
import { refKey } from "@/integrations/items/ladder";
import { count } from "@/integrations/items/phrasing";
import { formatDate, formatDateTime, formatTime } from "@/lib/dates";
import { hasText } from "@/lib/text";

function historyRows(events: readonly SourceOccurrence[]) {
	const submissions = new Set<string>();
	return events.filter(({ kind, actor, occurredAt, ...facts }) => {
		if (
			kind !== "SUBMITTED" ||
			!hasActivityName(actor) ||
			Object.values<string | number | undefined>(facts).some(
				(value) => value !== undefined && value !== "",
			)
		) {
			return true;
		}
		const key = JSON.stringify([
			refKey(actor),
			actor.title,
			actor.nativeLabel,
			Math.floor(occurredAt.getTime() / 60_000),
		]);
		if (submissions.has(key)) {
			return false;
		}
		submissions.add(key);
		return true;
	});
}

export function WorkHistory({
	provider,
	events: occurrences,
	historyDetails,
	omitted = 0,
}: {
	provider: string;
	events: readonly SourceOccurrence[];
	historyDetails?: ReactElement;
	omitted?: number;
}) {
	const grammar = useActivityGrammar(provider);
	const events = historyRows(occurrences);
	if (events.length === 0 && !historyDetails) {
		return null;
	}
	const actors = events.flatMap(({ actor }) => (hasActivityName(actor) ? [actor] : []));
	return (
		<div data-agent-hidden className="grid gap-3">
			{historyDetails && <Suspense fallback={null}>{historyDetails}</Suspense>}
			{events.length > 0 && (
				<ItemScope items={actors}>
					<Timeline aria-label="Work history">
						{events.map(({ kind, occurredAt, actor, text }, index) => {
							const code = ACTIVITY_KINDS.find((candidate) => candidate === kind);
							const event = code
								? activityEvent(code, occurredAt, undefined, grammar)
								: grammar.artwork?.activity?.(kind);
							const Icon = event?.icon ?? HistoryIcon;
							const stamp = occurredAt.toISOString();
							const sameMinute = (other?: SourceOccurrence) =>
								other?.kind === kind &&
								other.occurredAt.toISOString().slice(0, 16) === stamp.slice(0, 16);
							const repeated = sameMinute(events[index - 1]) || sameMinute(events[index + 1]);
							return (
								<TimelineItem key={`${stamp}-${kind}-${index}`}>
									<TimelineMarker variant="icon">
										<Icon aria-hidden className={event && "ink" in event ? event.ink : undefined} />
									</TimelineMarker>
									<TimelineConnector />
									<TimelineTitle>
										{event?.label ?? "Activity"}
										{hasActivityName(actor) && (
											<>
												{" "}
												· <ItemReference to={actor} level="named" quiet interactive={false} />
											</>
										)}
									</TimelineTitle>
									<TimelineTime
										dateTime={stamp}
										title={repeated ? stamp : formatDateTime(occurredAt)}
									>
										{formatDate(occurredAt)}, {formatTime(occurredAt)}
										{repeated && <> · Event {events.length - index + omitted}</>}
									</TimelineTime>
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
			)}
			{omitted > 0 && (
				<p className="text-sm text-muted-foreground">
					{count(omitted, { one: "earlier event", many: "earlier events" })} omitted
				</p>
			)}
		</div>
	);
}
