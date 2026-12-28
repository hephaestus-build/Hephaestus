import { MessageSquareIcon, ReplyIcon } from "lucide-react";
import { type ReactNode, useState } from "react";
import type { PracticePageFeedback, ResultList } from "@/api/types.gen";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, statusToneClass } from "@/components/patterns/status/status-def";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { OutcomeStrip } from "@/components/practice-vocabulary/OutcomeStrip";
import { Button } from "@/components/ui/button";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Toggle } from "@/components/ui/toggle";
import { formatDateTime, formatShortDay } from "@/lib/dates";
import { itemName } from "@/lib/item-kinds";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";

interface PracticeWorkReviewHistoryProps {
	state: PanelState<{ results: ResultList[] }>;
	feedback: readonly PracticePageFeedback[];
	selected?: string;
	onSelect: (id: string) => void;
	more?: ReactNode;
}

type WorkEvent =
	| { id: string; at: Date; kind: "review"; result: ResultList }
	| { id: string; at: Date; kind: "feedback" | "answer" };

function eventsOf(results: readonly ResultList[], feedback: readonly PracticePageFeedback[]) {
	const work = new Map<string, { item: ResultList["item"]; events: WorkEvent[] }>();
	for (const result of results) {
		const row = work.get(result.item.id) ?? { item: result.item, events: [] };
		row.events.push({ id: result.id, at: result.recordedAt, kind: "review", result });
		work.set(result.item.id, row);
	}
	for (const card of feedback) {
		if (card.withdrawn || card.readAt === null) {
			continue;
		}
		const item = card.evidence[0]?.item;
		// A pattern can use several pieces of work. Its answer belongs to the card in that case.
		if (item === undefined || !card.evidence.every(({ item: basis }) => basis.id === item.id)) {
			continue;
		}
		const row = work.get(item.id);
		row?.events.push({ id: card.id, at: card.readAt, kind: "feedback" });
		if (card.response?.createdAt !== undefined && card.response.resolution !== undefined) {
			row?.events.push({ id: card.id, at: card.response.createdAt, kind: "answer" });
		}
	}
	return Array.from(work.values(), (row) => ({
		...row,
		events: row.events.sort((left, right) => left.at.getTime() - right.at.getTime()),
	}));
}

const MONTH = new Intl.DateTimeFormat(undefined, { month: "long", year: "numeric" });

function monthGroups(events: WorkEvent[]) {
	const byMonth = new Map<string, WorkEvent[]>();
	for (const event of events) {
		const month = MONTH.format(event.at);
		const group = byMonth.get(month) ?? [];
		group.push(event);
		byMonth.set(month, group);
	}
	return [...byMonth.entries()];
}

function WorkEventMark({
	event,
	selected,
	onSelect,
}: {
	event: WorkEvent;
	selected?: string;
	onSelect: (id: string) => void;
}) {
	const at = formatDateTime(event.at);
	if (event.kind !== "review") {
		const Icon = event.kind === "feedback" ? MessageSquareIcon : ReplyIcon;
		const label = event.kind === "feedback" ? "Feedback read" : "Your answer";
		return (
			<span className="inline-flex items-center gap-1 text-xs text-muted-foreground" title={at}>
				<Icon aria-hidden className="size-4" />
				{label} · <time dateTime={event.at.toISOString()}>{at}</time>
			</span>
		);
	}
	const { icon: Icon, label, badgeVariant } = definitionFor(OUTCOME_DEFS, event.result.outcome);
	return (
		<Toggle
			variant="outline"
			size="sm"
			onPressedChange={() => onSelect(event.id)}
			pressed={selected === event.id}
			aria-label={`${itemName(event.result.item)} · ${at} · ${label}`}
		>
			<Icon aria-hidden className={statusToneClass(badgeVariant)} />
			<time dateTime={event.at.toISOString()}>{formatShortDay(event.at)}</time>
		</Toggle>
	);
}

function WorkEventSequence({
	events,
	selected,
	onSelect,
}: {
	events: WorkEvent[];
	selected?: string;
	onSelect: (id: string) => void;
}) {
	const months = monthGroups(events);
	return (
		<div className="flex flex-wrap gap-2">
			{months.map(([month, group], index) => {
				const marks = (
					<div className="flex flex-wrap items-center gap-x-2 gap-y-1">
						{group.map((event) => (
							<WorkEventMark
								key={`${event.kind}-${event.id}`}
								event={event}
								selected={selected}
								onSelect={onSelect}
							/>
						))}
					</div>
				);
				return months.length === 1 ? (
					<div key={month}>{marks}</div>
				) : (
					<Collapsible
						key={month}
						defaultOpen={index === months.length - 1 || group.some(({ id }) => id === selected)}
					>
						<CollapsibleSummary>
							{month} · {formatNumber(group.filter(({ kind }) => kind === "review").length)} reviews
						</CollapsibleSummary>
						<CollapsibleContent>{marks}</CollapsibleContent>
					</Collapsible>
				);
			})}
		</div>
	);
}

export function PracticeWorkReviewHistory({
	state,
	feedback,
	selected,
	onSelect,
	more,
}: PracticeWorkReviewHistoryProps) {
	const [table, setTable] = useState(false);
	const results = state.status === "ready" ? state.results : [];
	const rows = eventsOf(results, feedback);
	const count = `${formatNumber(rows.length)} ${rows.length === 1 ? "piece" : "pieces"} of work · ${formatNumber(results.length)} ${results.length === 1 ? "review" : "reviews"} shown`;
	return (
		<Section
			id="practice-history"
			title="Work reviewed for this practice"
			description={rows.length > 0 ? `${count}. In recorded order.` : undefined}
			actions={
				rows.length > 0 ? (
					<Button variant="outline" size="sm" onClick={() => setTable(!table)}>
						{table ? "Show as timeline" : "Show as table"}
					</Button>
				) : undefined
			}
		>
			{state.status === "loading" && (
				<div role="status" aria-label="Loading work" aria-busy="true">
					<Skeleton className="h-24 w-full" />
				</div>
			)}
			{state.status === "error" && (
				<QueryErrorAlert
					title="We could not load your reviewed work"
					error={state.error}
					pending={state.pending}
					onRetry={state.onRetry}
				/>
			)}
			{state.status === "ready" && rows.length === 0 && (
				<p className="text-sm text-muted-foreground">No reviewed work in this period.</p>
			)}
			{rows.length > 0 && (
				<OutcomeStrip
					label="Review outcomes in this period"
					slots={Object.entries(OUTCOME_DEFS).map(([key, def]) => ({
						key,
						def,
						count: results.filter(({ outcome }) => outcome === key).length,
					}))}
				/>
			)}
			{table ? (
				<Table>
					<TableHeader>
						<TableRow>
							<TableHead scope="col">Work</TableHead>
							<TableHead scope="col">Reviews and feedback by time</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{rows.map(({ item, events }) => (
							<TableRow key={item.id}>
								<TableCell>
									{itemName(item)} {item.title}
								</TableCell>
								<TableCell>
									<WorkEventSequence {...{ events, selected, onSelect }} />
								</TableCell>
							</TableRow>
						))}
					</TableBody>
				</Table>
			) : (
				<ul className="divide-y border-y" aria-label="Reviewed work">
					{rows.map(({ item, events }) => (
						<li
							key={item.id}
							className="grid items-start gap-2 py-3 sm:grid-cols-[minmax(10rem,1fr)_2fr]"
						>
							<p className="text-sm font-medium">
								{itemName(item)} {item.title}
							</p>
							<WorkEventSequence {...{ events, selected, onSelect }} />
						</li>
					))}
				</ul>
			)}
			{more}
		</Section>
	);
}
