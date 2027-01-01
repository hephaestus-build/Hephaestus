import {
	Timeline,
	TimelineConnector,
	TimelineDescription,
	TimelineItem,
	TimelineMarker,
	TimelineTime,
	TimelineTitle,
} from "@/components/ui/timeline";
import { useNow } from "@/lib/hooks/use-now";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { formatDate, formatTime, timeAgo } from "@/lib/dates";
import { isVisibleReference, type Visible } from "@/domain/items/item-reference";
import {
	missingText,
	partName,
	sameEnd,
	wordsOf,
	type ContextEvent,
	type WordsFor,
} from "./context";
import { eventWords } from "./event-defs";
import { fieldLabel } from "./relation-defs";

export interface ItemEventsProps {
	/** Newest first, as the read returns them. */
	events: readonly ContextEvent[];
	/** The item whose page this is. An event about other work names that work. */
	here?: Visible;
	/** The tool of the work that an event is about names the event. */
	wordsFor?: WordsFor;
	/** The list holds every event from this moment on. Absent when it holds all of them. */
	completeSince?: Date;
	/** Set when the read returned less than the tool has. */
	missing?: string;
}

/**
 * What happened to a piece of work, or to the work that a filter selects.
 * The list never claims more than it holds: it says from when it is complete.
 */
export function ItemEvents({ events, here, wordsFor, completeSince, missing }: ItemEventsProps) {
	const now = useNow();
	if (events.length === 0 && completeSince === undefined && missing === undefined) {
		return null;
	}
	const named = events.flatMap(({ actor, about }) =>
		[actor, about.reference].filter((to) => isVisibleReference(to)),
	);
	return (
		<div className="grid gap-3 text-sm">
			{events.length > 0 && (
				<ItemScope items={named}>
					<Timeline aria-label="History">
						{events.map(({ id, type, time, about, actor, fields }) => {
							const words = wordsOf(about, wordsFor);
							const { label, icon: Icon } = eventWords(type, words);
							const elsewhere = here === undefined || !sameEnd(about, here);
							const details = Object.entries(fields);
							return (
								<TimelineItem key={id}>
									<TimelineMarker variant="icon">
										<Icon aria-hidden />
									</TimelineMarker>
									<TimelineConnector />
									<TimelineTitle>
										{label}
										{actor !== undefined && (
											<>
												{" "}
												· <ItemReference to={actor} level="named" quiet interactive={false} />
											</>
										)}
									</TimelineTitle>
									<TimelineTime
										dateTime={time.toISOString()}
										title={`${formatDate(time)}, ${formatTime(time)}`}
									>
										{timeAgo(time, now)}
									</TimelineTime>
									{(elsewhere || about.part !== undefined || details.length > 0) && (
										<TimelineDescription>
											<span className="flex min-w-0 flex-wrap items-baseline gap-x-3 gap-y-0.5">
												{elsewhere && <ItemReference to={about.reference} level="named" />}
												{about.part !== undefined && (
													<span>{partName(about.part.type, words)}</span>
												)}
												{details.map(([name, value]) => (
													<span key={name}>
														{fieldLabel(name, words)}:{" "}
														<bdi className="text-foreground">{value}</bdi>
													</span>
												))}
											</span>
										</TimelineDescription>
									)}
								</TimelineItem>
							);
						})}
					</Timeline>
				</ItemScope>
			)}
			{completeSince !== undefined && (
				<p className="text-muted-foreground">
					Complete since {formatDate(completeSince)}. Earlier events are not in this list.
				</p>
			)}
			{missing !== undefined && <p className="text-muted-foreground">{missingText(missing)}</p>}
		</div>
	);
}
