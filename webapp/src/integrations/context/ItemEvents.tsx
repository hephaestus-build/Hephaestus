import type { ReactNode } from "react";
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
	type ChangeSide,
	type ContextEvent,
	type Coverage,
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
	/** Since when Hephaestus follows this work, and when it did not. */
	coverage?: Coverage;
	/** Set when the read returned less than the tool has. */
	missing?: string;
}

function Side({ side }: { side: ChangeSide }) {
	if ("reference" in side) {
		return <ItemReference to={side.reference} level="named" quiet interactive={false} />;
	}
	if ("omitted" in side) {
		return leftOut(side.omitted);
	}
	return <bdi className="text-foreground">{side.text}</bdi>;
}

function time(moment: Date, ago?: ReactNode) {
	const exact = `${formatDate(moment)}, ${formatTime(moment)}`;
	return (
		<time dateTime={moment.toISOString()} title={ago === undefined ? undefined : exact}>
			{ago ?? exact}
		</time>
	);
}

function leftOut(reason: string) {
	return reason === "too_long" ? "too long to show" : "not shown";
}

function Change({ old, next }: { old?: ChangeSide; next?: ChangeSide }) {
	if (old !== undefined && next !== undefined && "omitted" in old && "omitted" in next) {
		return `changed, ${leftOut(next.omitted)}`;
	}
	return (
		<>
			{old !== undefined && next === undefined && "was "}
			{old !== undefined && <Side side={old} />}
			{old !== undefined && next !== undefined && (
				<>
					{" "}
					<span aria-hidden>→</span>
					<span className="sr-only">changed to</span>{" "}
				</>
			)}
			{next !== undefined && <Side side={next} />}
		</>
	);
}

/**
 * What happened to a piece of work, or to the work that a filter selects.
 * The list never says that it is complete: it says since when Hephaestus follows the work.
 */
export function ItemEvents({ events, here, wordsFor, coverage, missing }: ItemEventsProps) {
	const now = useNow();
	if (events.length === 0 && coverage === undefined && missing === undefined) {
		return null;
	}
	const named = events.flatMap(({ actor, about, changes }) =>
		[
			actor,
			about.reference,
			...changes.flatMap((change) =>
				[change.old, change.new].map((side) =>
					side !== undefined && "reference" in side ? side.reference : undefined,
				),
			),
		].filter((to) => isVisibleReference(to)),
	);
	return (
		<div className="grid gap-3 text-sm">
			{events.length > 0 && (
				<ItemScope items={named}>
					<Timeline aria-label="History">
						{events.map(({ id, type, time: when, about, actor, changes }) => {
							const words = wordsOf(about, wordsFor);
							const { label, icon: Icon } = eventWords(type, words);
							const elsewhere = here === undefined || !sameEnd(about, here);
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
									<TimelineTime render={<span />}>
										{when instanceof Date ? (
											time(when, timeAgo(when, now))
										) : (
											<>
												between {time(when.after)} and {time(when.before)}
											</>
										)}
									</TimelineTime>
									{(elsewhere || about.part !== undefined || changes.length > 0) && (
										<TimelineDescription>
											<span className="flex min-w-0 flex-wrap items-baseline gap-x-3 gap-y-0.5">
												{elsewhere && <ItemReference to={about.reference} level="named" />}
												{about.part !== undefined && (
													<span>{partName(about.part.type, words)}</span>
												)}
												{changes.map(({ field, old, new: next }) => (
													<span key={field}>
														{fieldLabel(field, words)}: <Change old={old} next={next} />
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
			{coverage !== undefined && (
				<p className="text-muted-foreground">
					{[
						`Seen since ${formatDate(coverage.followedSince)}.`,
						...(coverage.gaps ?? []).map(({ from, until }) =>
							until === undefined
								? `Not seen since ${formatDate(from)}.`
								: `Not seen from ${formatDate(from)} to ${formatDate(until)}.`,
						),
					].join(" ")}
				</p>
			)}
			{missing !== undefined && <p className="text-muted-foreground">{missingText(missing)}</p>}
		</div>
	);
}
