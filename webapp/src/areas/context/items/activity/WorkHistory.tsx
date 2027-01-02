import { HistoryIcon } from "lucide-react";
import { Suspense, type ReactElement } from "react";
import type { SourceOccurrence, VisibleReference, WorkDiscussions } from "@/api/types.gen";
import { useActivityGrammar } from "@/areas/context/items/activity/activity-grammar";
import { activityKind } from "@/areas/context/items/activity/activity-kind-defs";
import { LoadMore, type LoadMoreProps } from "@/components/patterns/results/LoadMore";
import {
	Timeline,
	TimelineItem,
	TimelineTitle,
	TimelineTime,
	TimelineDescription,
	TimelineMarker,
	TimelineConnector,
} from "@/components/ui/timeline";
import { codeCitationLocator } from "@/domain/evidence/evidence-source-defs";
import { refKey } from "@/domain/items/item-reference";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { ProviderLink } from "@/domain/items/ProviderLink";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { formatDate, timeAgo, formatTime } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import { firstNonBlank, hasText } from "@/lib/text";

/** An account ID alone does not give the reader a name for the person who acted. */
function hasActivityName(person?: VisibleReference): person is VisibleReference {
	return (
		isAvailableReference(person) &&
		(hasText(person.title?.trim()) || hasText(person.nativeLabel?.trim()))
	);
}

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
	discussions,
	historyDetails,
	earlier,
}: {
	provider: string;
	events: readonly SourceOccurrence[];
	discussions?: WorkDiscussions;
	historyDetails?: ReactElement;
	/** Older events are stored than the listed ones. */
	earlier?: Pick<LoadMoreProps, "hasMore" | "isLoadingMore" | "onLoadMore" | "loadMoreError">;
}) {
	const now = useNow();
	const grammar = useActivityGrammar(provider);
	const displayed = new Set(
		discussions?.threads.flatMap(({ id, comments }) =>
			comments.filter(({ url }) => hasText(url)).map(({ url }) => JSON.stringify([id, url])),
		),
	);
	const events = historyRows(occurrences).map((event) =>
		event.kind === "CODE_COMMENTED" && displayed.has(JSON.stringify([event.threadId, event.url]))
			? { ...event, text: undefined }
			: event,
	);
	if (events.length === 0 && !historyDetails) {
		return null;
	}
	const named = (actor: VisibleReference) =>
		grammar.artwork?.namesByLogin === true && isAvailableReference(actor)
			? { ...actor, title: firstNonBlank(actor.nativeLabel, actor.title) }
			: actor;
	const actors = events.flatMap(({ actor }) => (hasActivityName(actor) ? [named(actor)] : []));
	return (
		<div data-agent-hidden className="grid gap-3">
			{historyDetails && <Suspense fallback={null}>{historyDetails}</Suspense>}
			{events.length > 0 && (
				<ItemScope items={actors}>
					<Timeline aria-label="Work history">
						{events.map(({ kind, occurredAt, actor, text, path, line, url }, index) => {
							const event = activityKind(kind, grammar) ?? grammar.artwork?.activity?.(kind);
							const Icon = event?.icon ?? HistoryIcon;
							const stamp = occurredAt.toISOString();
							const location =
								hasText(path) && line !== undefined && line > 0
									? codeCitationLocator({ path, startLine: line })
									: path;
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
												·{" "}
												<ItemReference to={named(actor)} level="named" quiet interactive={false} />
											</>
										)}
									</TimelineTitle>
									<TimelineTime
										dateTime={stamp}
										title={`${formatDate(occurredAt)}, ${formatTime(occurredAt)}`}
									>
										<ProviderLink href={hasText(location) ? undefined : url}>
											{timeAgo(occurredAt, now)}
										</ProviderLink>
									</TimelineTime>
									{(hasText(text) || hasText(location)) && (
										<TimelineDescription>
											<span className="grid min-w-0 justify-items-start gap-1">
												{hasText(location) && (
													<ProviderLink href={url}>
														<code dir="ltr" className="text-xs wrap-anywhere">
															{location}
														</code>
													</ProviderLink>
												)}
												{hasText(text) && (
													<span className="wrap-anywhere whitespace-pre-wrap">{text}</span>
												)}
											</span>
										</TimelineDescription>
									)}
								</TimelineItem>
							);
						})}
					</Timeline>
				</ItemScope>
			)}
			{earlier && (
				<LoadMore
					{...earlier}
					items="earlier"
					loadOnPress
					failedTitle="We could not load earlier activity"
				/>
			)}
		</div>
	);
}
