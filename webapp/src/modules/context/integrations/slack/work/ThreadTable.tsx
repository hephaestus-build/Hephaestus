import type { ReactElement } from "react";

import type { SlackThreadRow, WorkCount } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { LoadMore } from "@/components/patterns/results/LoadMore";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { ItemReference, ItemScope } from "@/domain/items/ItemReference";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import { firstNonBlank } from "@/lib/text";
import { NoWork, StillImporting } from "@/modules/context/queries/work/NoWork";
import { WorkReference } from "@/modules/context/queries/work/WorkRow";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

/** More names than this make a row of one thread as tall as a paragraph. */
const MOST_PEOPLE = 3;

export interface ThreadTableProps {
	state: PanelState<{ threads: readonly SlackThreadRow[]; total?: WorkCount } & MorePages>;
	/** The names of the tools of the list whose first import still runs. The table says so, also when it is empty. */
	importing?: readonly string[];
	itemLink: (id: string, type?: string) => ReactElement;
	/** The threads of one channel. */
	channelLink: (channelId: string) => ReactElement;
}

/** Slack threads, the one with the last message first, with who wrote and whether somebody replied. */
export function ThreadTable({ state, importing, itemLink, channelLink }: ThreadTableProps) {
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading threads…">
				<div className="space-y-2">
					<Skeleton className="h-12 w-full" />
					<Skeleton className="h-12 w-full" />
				</div>
			</LoadingRegion>
		);
	}
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load the threads" {...state} />;
	}
	const { threads, total, refreshFailure, ...more } = state;
	return (
		<div data-agent-hidden className="min-w-0 space-y-2">
			{refreshFailure && (
				<QueryErrorAlert title="We could not refresh the threads" {...refreshFailure} />
			)}
			{threads.length === 0 && !more.hasMore ? (
				<NoWork title="No threads in this period" importing={importing} />
			) : (
				<>
					<StillImporting importing={importing} />
					{total && (
						<p role="status" className="text-sm text-muted-foreground">
							{formatNumber(total.count)} {total.count === 1 ? "thread" : "threads"}
						</p>
					)}
					<ItemScope items={threads.map(({ reference }) => reference)}>
						<Table aria-label="Threads" stacked>
							<TableHeader>
								<TableRow variant="static">
									<TableHead className="w-full">Thread</TableHead>
									<TableHead>Channel</TableHead>
									<TableHead>Started</TableHead>
									<TableHead>People</TableHead>
									<TableHead numeric>Replies</TableHead>
									<TableHead>Last message</TableHead>
								</TableRow>
							</TableHeader>
							<TableBody>
								{threads.map((thread) => (
									<ThreadLine
										key={thread.id}
										thread={thread}
										itemLink={itemLink}
										channelLink={channelLink}
									/>
								))}
							</TableBody>
						</Table>
					</ItemScope>
				</>
			)}
			<LoadMore {...more} items="more threads" loadOnPress />
		</div>
	);
}

function ThreadLine({
	thread,
	itemLink,
	channelLink,
}: { thread: SlackThreadRow } & Pick<ThreadTableProps, "itemLink" | "channelLink">) {
	const { id, reference, channelId, author, participants, lastReplyBy, answered } = thread;
	const { place } = reference;
	const channel = isAvailableReference(place)
		? firstNonBlank(place.nativeLabel, place.title, place.path)
		: undefined;
	const others = participants.length - MOST_PEOPLE;
	return (
		<TableRow>
			<TableCell className="min-w-56 whitespace-normal">
				<WorkReference item={reference} itemId={id} itemLink={itemLink} hidePlace />
			</TableCell>
			<TableCell label="Channel" className="max-w-48 whitespace-normal">
				{channel !== undefined && (
					<InlineLink tone="inherit" render={channelLink(channelId)}>
						<bdi className="wrap-anywhere">{channel}</bdi>
					</InlineLink>
				)}
			</TableCell>
			<TableCell label="Started">
				<TimeBy at={thread.startedAt} by={author} />
			</TableCell>
			<TableCell label="People" className="max-w-56 whitespace-normal">
				{participants.length > 0 && (
					<span className="flex flex-wrap items-center gap-x-2 gap-y-1 text-muted-foreground">
						{participants.slice(0, MOST_PEOPLE).map((person) => (
							<ItemReference key={person.id} to={person} level="named" quiet />
						))}
						{others > 0 && <span>and {formatNumber(others)} more</span>}
					</span>
				)}
			</TableCell>
			<TableCell numeric label="Replies">
				{/* A thread of which Slack can hold replies that are not here claims no silence. */}
				{answered === false ? "No reply yet" : formatNumber(thread.replies)}
			</TableCell>
			<TableCell label="Last message">
				<TimeBy at={thread.lastMessageAt} by={lastReplyBy} />
			</TableCell>
		</TableRow>
	);
}

function TimeBy({ at, by }: { at: Date; by: SlackThreadRow["author"] }) {
	return (
		<span className="flex flex-wrap items-center gap-x-2">
			<RelativeTime value={at} />
			{by && (
				<span className="inline-flex items-center gap-1 text-muted-foreground">
					by <ItemReference to={by} level="named" quiet />
				</span>
			)}
		</span>
	);
}
