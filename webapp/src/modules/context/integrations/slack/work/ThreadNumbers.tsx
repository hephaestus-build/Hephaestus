import type { ReactElement, ReactNode } from "react";

import type { SlackChannel, SlackInsights, WorkCount } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { STAT_TILE_GRID, StatTile, StatTileSkeleton } from "@/components/patterns/metrics/StatTile";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { useWorkGlyph } from "@/domain/integrations/artwork";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

export interface ThreadNumbersProps {
	/** The numbers of the threads that the page lists. */
	state: PanelState<{ insights: SlackInsights }>;
	/** The channels in which the reader can read threads. They name the rows. */
	channels: readonly SlackChannel[];
	/** The list of the threads that a number counts, by the query of that number. */
	listLink: (query: string) => ReactElement;
}

/** Slack in numbers: the threads of the page, those that wait for a reply, and each channel. */
export function ThreadNumbers({ state, channels, listLink }: ThreadNumbersProps) {
	const ThreadGlyph = useWorkGlyph("slack.thread", "SLACK");
	const MessageGlyph = useWorkGlyph("chat.message", "SLACK");
	if (state.status === "error") {
		return <QueryErrorAlert title="We could not load the numbers of the threads" {...state} />;
	}
	if (state.status === "loading") {
		return (
			<LoadingRegion label="Loading the numbers of the threads…">
				<div className="@container">
					<div className={STAT_TILE_GRID}>
						<StatTileSkeleton />
						<StatTileSkeleton />
						<StatTileSkeleton />
					</div>
				</div>
			</LoadingRegion>
		);
	}
	const { threads, unanswered, messages, complete, channels: rows } = state.insights;
	const names = new Map(channels.map(({ id, name }) => [id, name]));
	const count = (value: WorkCount): ReactNode => (
		<InlineLink tone="count" render={value.count > 0 ? listLink(value.query) : undefined}>
			{formatNumber(value.count)}
		</InlineLink>
	);
	return (
		<div data-agent-hidden className="space-y-6">
			{!complete && (
				<p role="status" className="text-sm text-muted-foreground">
					Some channels did not answer in time. Their threads are missing here.
				</p>
			)}
			<div className="@container">
				<div className={STAT_TILE_GRID}>
					<StatTile
						icon={<ThreadGlyph aria-hidden className="size-4 shrink-0" />}
						title="Threads"
						value={formatNumber(threads.count)}
						qualifier="with a message"
					/>
					{unanswered && (
						<StatTile
							icon={<ThreadGlyph aria-hidden className="size-4 shrink-0" />}
							title="No reply yet"
							value={count(unanswered)}
							qualifier={unanswered.count === 1 ? "thread" : "threads"}
						/>
					)}
					<StatTile
						icon={<MessageGlyph aria-hidden className="size-4 shrink-0" />}
						title="Messages"
						value={formatNumber(messages)}
						qualifier="in these threads"
					/>
				</div>
			</div>
			{rows.length > 0 && (
				<Section title="Channels">
					<Table aria-label="Channels">
						<TableHeader>
							<TableRow variant="static">
								<TableHead pinned className="w-full">
									Channel
								</TableHead>
								<TableHead numeric>Threads</TableHead>
								{unanswered && <TableHead numeric>No reply yet</TableHead>}
								<TableHead numeric>Messages</TableHead>
								<TableHead>Last message</TableHead>
							</TableRow>
						</TableHeader>
						<TableBody>
							{rows.map((row) => {
								const name = names.get(row.channelId);
								return (
									<TableRow key={row.channelId}>
										<TableCell pinned className="min-w-36 whitespace-normal">
											<bdi className="wrap-anywhere">
												{name === undefined ? "Unknown channel" : `#${name}`}
											</bdi>
										</TableCell>
										<TableCell numeric>{count(row.threads)}</TableCell>
										{unanswered && (
											<TableCell numeric>{row.unanswered && count(row.unanswered)}</TableCell>
										)}
										<TableCell numeric>{formatNumber(row.messages)}</TableCell>
										<TableCell className="text-muted-foreground">
											<RelativeTime value={row.lastMessageAt} />
										</TableCell>
									</TableRow>
								);
							})}
						</TableBody>
					</Table>
				</Section>
			)}
		</div>
	);
}
