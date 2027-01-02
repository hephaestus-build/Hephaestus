import type { ItemPartsGap } from "@/api/types.gen";
import {
	Timeline,
	TimelineConnector,
	TimelineDescription,
	TimelineItem,
	TimelineMarker,
	TimelineTime,
	TimelineTitle,
} from "@/components/ui/timeline";
import type { Visible } from "@/domain/items/item-reference";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import { formatDate, formatTime, timeAgo } from "@/lib/dates";
import { useNow } from "@/lib/hooks/use-now";
import {
	missingText,
	partPhrase,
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
	missing?: ItemPartsGap;
}

function Side({ side }: { side: ChangeSide }) {
	if ("reference" in side) {
		return isVisibleReference(side.reference) ? (
			<ItemReference to={side.reference} level="named" quiet interactive={false} />
		) : (
			"not available"
		);
	}
	if ("omitted" in side) {
		return leftOut(side.omitted);
	}
	return <bdi className="text-foreground">{side.text}</bdi>;
}

function exact(when: Date) {
	return `${formatDate(when)}, ${formatTime(when)}`;
}

function moment(when: Date) {
	return <time dateTime={when.toISOString()}>{exact(when)}</time>;
}

/** A gap within one day names the day once. */
function gapText(from: string, until?: string) {
	if (until === undefined) {
		return `Hephaestus stopped following this on ${from}.`;
	}
	return from === until
		? `Hephaestus did not follow this for a time on ${from}.`
		: `Hephaestus did not follow this from ${from} to ${until}.`;
}

function leftOut(reason: string) {
	return reason === "too_long" ? "too long to show" : "not shown";
}

function Change({ old, next }: { old?: ChangeSide; next?: ChangeSide }) {
	if (old !== undefined && "omitted" in old && (next === undefined || "omitted" in next)) {
		return `${next === undefined ? "removed" : "changed"}, ${leftOut(old.omitted)}`;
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
 * The list never says that it is complete: it says since when Hephaestus has followed the work.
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
					<Timeline aria-label="Work history">
						{events.map(({ id, type, time: when, about, actor, changes }) => {
							const words = wordsOf(about, wordsFor);
							const { label, icon: Icon } = eventWords(type, words);
							const elsewhere = here === undefined || !sameEnd(about, here);
							const between = when instanceof Date ? undefined : when;
							const shown = changes.filter(({ old, new: next }) => old ?? next);
							return (
								<TimelineItem key={id}>
									<TimelineMarker variant="icon">
										<Icon aria-hidden />
									</TimelineMarker>
									<TimelineConnector />
									<TimelineTitle>
										{label}
										{isVisibleReference(actor) && (
											<>
												{" "}
												· <ItemReference to={actor} level="named" quiet interactive={false} />
											</>
										)}
									</TimelineTitle>
									{when instanceof Date && (
										<TimelineTime dateTime={when.toISOString()} title={exact(when)}>
											{timeAgo(when, now)}
										</TimelineTime>
									)}
									{(between !== undefined ||
										elsewhere ||
										about.part !== undefined ||
										shown.length > 0) && (
										<TimelineDescription>
											<span className="flex min-w-0 flex-wrap items-baseline gap-x-3 gap-y-0.5">
												{between !== undefined && (
													<span>
														between {moment(between.after)} and {moment(between.before)}
													</span>
												)}
												{elsewhere && <ItemReference to={about.reference} level="named" />}
												{about.part !== undefined && (
													<span>in {partPhrase(about.part.type, words)}</span>
												)}
												{shown.map(({ field, old, new: next }, index) => (
													<span key={index}>
														{fieldLabel(field)}: <Change old={old} next={next} />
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
						`Hephaestus has followed this since ${formatDate(coverage.followedSince)}.`,
						...(coverage.gaps ?? []).map(({ from, until }) =>
							gapText(formatDate(from), until === undefined ? undefined : formatDate(until)),
						),
					].join(" ")}
				</p>
			)}
			{missing !== undefined && <p className="text-muted-foreground">{missingText(missing)}</p>}
		</div>
	);
}
