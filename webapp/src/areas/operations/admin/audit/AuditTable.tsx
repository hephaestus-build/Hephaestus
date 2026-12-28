import { History, ScrollText } from "lucide-react";
import { type ReactNode, useState } from "react";

import type { AuthEventView, ConfigAuditEntryView } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	Table,
	TableBody,
	TableCaption,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
	TableSkeleton,
} from "@/components/ui/table";

import type { AuditListState } from "./audit-list";

const LOGS = {
	events: {
		Icon: ScrollText,
		record: "event",
		caption: "Sign-in and account events, newest first",
		empty: "No events yet",
		description: "Sign-ins, role changes, and account deletions will appear here.",
	},
	changes: {
		Icon: History,
		record: "change",
		caption: "Settings changes, newest first",
		empty: "No settings changes yet",
		description:
			"Changes to settings, member roles, feature flags, and AI configuration will appear here.",
	},
};

type AuditRecord = AuthEventView | ConfigAuditEntryView;

interface AuditTableProps<Entry> {
	state: AuditListState<Entry>;
	log: keyof typeof LOGS;
	onResetFilters?: () => void;
	/** Column headings and their placeholder widths, between Time and Details. */
	columns: Record<string, string>;
	renderEntry: (entry: Entry) => { label: string; cells: ReactNode };
	renderDetails: (
		entry: Entry,
		sheet: { open: boolean; onOpenChange: (open: boolean) => void },
	) => ReactNode;
}

/** Shared request states, row actions and paging for the event and settings logs. */
export function AuditTable<Entry extends AuditRecord>({
	state,
	onResetFilters,
	...table
}: AuditTableProps<Entry>) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load the audit log"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	const { Icon, empty, description } = LOGS[table.log];
	return (
		<div className="space-y-4">
			{state.status === "ready" && state.refreshFailure !== undefined && (
				<QueryErrorAlert title="We could not refresh the audit log" {...state.refreshFailure} />
			)}
			{state.status === "ready" && state.rows.length === 0 ? (
				<EmptyState
					icon={<Icon aria-hidden />}
					title={onResetFilters ? `No ${table.log} match your filters` : empty}
					description={onResetFilters ? undefined : description}
					action={
						onResetFilters && (
							<Button variant="outline" onClick={onResetFilters}>
								Clear filters
							</Button>
						)
					}
				/>
			) : (
				<AuditRows
					key={state.status}
					list={state.status === "ready" ? state : undefined}
					{...table}
				/>
			)}
		</div>
	);
}

// An access refusal, an empty result or a new read must unmount the open sheet.
// A failed refresh of the same rows keeps it open.
function AuditRows<Entry extends AuditRecord>({
	list,
	log,
	columns,
	renderEntry,
	renderDetails,
}: Omit<AuditTableProps<Entry>, "state" | "onResetFilters"> & {
	list?: Extract<AuditListState<Entry>, { status: "ready" }>;
}) {
	const [detail, setDetail] = useState<Entry | null>(null);
	const [open, setOpen] = useState(false);
	const { record, caption } = LOGS[log];
	const widths = ["w-24", ...Object.values(columns), null];

	return (
		<>
			<Table
				bordered
				containerClassName={log === "changes" && list ? "@container/audit" : undefined}
				className="@max-3xl/audit:block"
				aria-busy={!list || list.isLoadingMore || undefined}
			>
				<TableCaption className="sr-only">{caption}</TableCaption>
				<TableHeader className="@max-3xl/audit:sr-only">
					<TableRow>
						<TableHead scope="col" className="w-px">
							Time
						</TableHead>
						{Object.keys(columns).map((label) => (
							<TableHead key={label} scope="col">
								{label}
							</TableHead>
						))}
						<TableHead scope="col" className="w-0 text-right">
							<span className="sr-only">Details</span>
						</TableHead>
					</TableRow>
				</TableHeader>
				{list && (
					<TableBody className="@max-3xl/audit:block">
						{list.rows.map((entry) => {
							const { label, cells } = renderEntry(entry);
							const reference = entry.id == null ? "" : `, ${record} #${entry.id}`;
							return (
								<TableRow
									key={entry.id}
									className="@max-3xl/audit:grid @max-3xl/audit:grid-cols-3 @max-3xl/audit:items-center"
									variant={
										open && detail?.id != null && detail.id === entry.id ? "highlighted" : "default"
									}
								>
									<TableCell className="whitespace-nowrap text-muted-foreground @max-3xl/audit:col-span-2">
										<RelativeTime value={entry.occurredAt} />
									</TableCell>
									{cells}
									<TableCell className="text-right @max-3xl/audit:col-start-3 @max-3xl/audit:row-start-1">
										<Button
											variant="ghost"
											size="sm"
											aria-label={`View details for ${label}${reference}`}
											onClick={() => {
												setDetail(entry);
												setOpen(true);
											}}
										>
											View details
										</Button>
									</TableCell>
								</TableRow>
							);
						})}
					</TableBody>
				)}
				{(!list || list.isLoadingMore) && (
					<TableSkeleton
						columns={widths}
						rows={list ? LOADING_MORE_ROWS : 8}
						continues={list !== undefined}
					/>
				)}
			</Table>

			{list && <LoadMore {...list} loadOnPress items={`more ${log}`} />}

			{detail && renderDetails(detail, { open, onOpenChange: setOpen })}
		</>
	);
}
