import { ArchiveRestore, RefreshCw } from "lucide-react";
import { useId, useState } from "react";

import type { RestoreBarrier, RestoreOutcomeCount, RestoreSend } from "@/api/types.gen";
import { ConfirmDialog } from "@/components/common/ConfirmDialog";
import { InfiniteListEnd, LOADING_MORE_ROWS } from "@/components/common/InfiniteListEnd";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { RelativeTime } from "@/components/common/RelativeTime";
import { definitionFor } from "@/components/common/status-def";
import { StatusBadge } from "@/components/common/StatusBadge";
import { TableRowsSkeleton } from "@/components/common/TableRowsSkeleton";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardAction,
	CardContent,
	CardDescription,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import { RESTORE_OUTCOME_DEFS, RESTORE_SEND_KIND_LABELS } from "./restore-barrier-defs";

/** The barrier as the card shows it: its state, its counts, and the sends of every loaded page. */
export type RestoreBarrierView = Pick<
	RestoreBarrier,
	"state" | "heldSince" | "liftedAt" | "counts" | "liftCounts" | "someNotListed"
> & { sends: RestoreSend[] };

export type RestoreBarrierCardState =
	| { status: "loading" }
	| { status: "error"; error: unknown; pending: boolean; onRetry: () => void }
	| ({ status: "ready"; barrier: RestoreBarrierView } & MorePages);

/** The answer to the last stop. A failure without words of its own here goes to a toast. */
export type RestoreStopOutcome =
	| { status: "stopped"; stopped: number; stillPending: number }
	/** The hold ended or a new restore started after the list was read. */
	| { status: "changed" }
	/** The stop could not be recorded, so it changed nothing. */
	| { status: "unavailable" };

export interface RestoreBarrierCardProps {
	state: RestoreBarrierCardState;
	stopOutcome?: RestoreStopOutcome;
	stopping: boolean;
	onRefresh: () => void;
	/** Takes the barrier's `heldSince` as read: the string names the barrier to the microsecond. */
	onStop: (heldSince: string) => void;
}

const SEND_COLUMNS = ["w-40", "w-28", "w-32", "w-20"] as const;

function sendsLabel(count: number): string {
	return count === 1 ? "1 send" : `${count} sends`;
}

/**
 * The sends that a database restore held, for an instance admin: what each check found, and a stop for checks that
 * cannot end. Instance console only: a restore holds the sends of every workspace.
 */
export function RestoreBarrierCard({
	state,
	stopOutcome,
	stopping,
	onRefresh,
	onStop,
}: RestoreBarrierCardProps) {
	return (
		<Card>
			<CardHeader>
				<CardTitle className="flex items-center gap-2">
					<ArchiveRestore className="size-4 text-muted-foreground" aria-hidden />
					Sends held after a restore
				</CardTitle>
				<CardDescription>
					After a restore, Hephaestus holds every send that was on its way. It asks GitHub, GitLab
					or Slack whether each one already went out, so nothing is sent twice.
				</CardDescription>
				{state.status === "ready" && (
					<CardAction>
						<Button
							type="button"
							variant="ghost"
							size="sm"
							pending={state.isRefreshing === true && !state.isLoadingMore}
							onClick={onRefresh}
						>
							<RefreshCw data-icon="inline-start" aria-hidden />
							{state.isRefreshing === true && !state.isLoadingMore ? "Refreshing…" : "Refresh"}
						</Button>
					</CardAction>
				)}
			</CardHeader>
			<CardContent>
				{state.status === "loading" && <Skeleton className="h-24 rounded-lg" />}
				{state.status === "error" && (
					<QueryErrorAlert
						error={state.error}
						title="We could not load the held sends"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && (
					<ReadyBarrier
						state={state}
						stopOutcome={stopOutcome}
						stopping={stopping}
						onStop={onStop}
					/>
				)}
			</CardContent>
		</Card>
	);
}

function ReadyBarrier({
	state,
	stopOutcome,
	stopping,
	onStop,
}: Omit<RestoreBarrierCardProps, "state" | "onRefresh"> & {
	state: Extract<RestoreBarrierCardState, { status: "ready" }>;
}) {
	const { barrier } = state;
	const [confirming, setConfirming] = useState(false);
	return (
		<div className="flex flex-col gap-4">
			{state.refreshFailure !== undefined && (
				<QueryErrorAlert title="This list may be out of date" {...state.refreshFailure} />
			)}
			<AlertRegion>
				{stopOutcome !== undefined && <StopOutcome outcome={stopOutcome} />}
			</AlertRegion>
			{barrier.state === "NONE" ? (
				<p className="text-sm text-muted-foreground">No restore has held sends on this server.</p>
			) : (
				<>
					<BarrierSummary barrier={barrier} />
					{barrier.state === "UP" && (
						<div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border p-3">
							<p className="text-sm text-muted-foreground">
								If GitHub, GitLab or Slack cannot answer, you can stop the checks that still wait.
							</p>
							<Button
								type="button"
								variant="destructive-outline"
								pending={stopping}
								onClick={() => setConfirming(true)}
							>
								{stopping ? "Stopping…" : "Stop the checks…"}
							</Button>
						</div>
					)}
					<HeldSends state={state} />
				</>
			)}
			<ConfirmDialog
				subject={confirming ? barrier : null}
				title={() => "Stop the checks?"}
				description="Each send that still waits for its check is not sent, and stays listed as not proven. You cannot undo this. A send can only come again from where it started, such as a new review or a new message."
				confirmLabel="Stop the checks"
				onConfirm={(shown) => {
					if (shown.heldSince !== undefined) {
						onStop(shown.heldSince);
					}
				}}
				onClose={() => setConfirming(false)}
			/>
		</div>
	);
}

function BarrierSummary({ barrier }: { barrier: RestoreBarrierView }) {
	if (barrier.state === "UP") {
		return (
			<div className="flex flex-col gap-3">
				<div className="text-sm">
					Holding sends since <RelativeTime value={barrier.heldSince} />. Each one goes out, or not,
					when its check ends.
				</div>
				<OutcomeCounts counts={barrier.counts} />
			</div>
		);
	}
	return (
		<div className="flex flex-col gap-3">
			<div className="text-sm">
				The hold ended <RelativeTime value={barrier.liftedAt} />. It started{" "}
				<RelativeTime value={barrier.heldSince} />.
			</div>
			<OutcomeCounts counts={barrier.liftCounts ?? barrier.counts} />
			{barrier.someNotListed && (
				<Alert variant="warning">
					<AlertTitle>Some sends are no longer listed</AlertTitle>
					<AlertDescription>
						The counts are from the end of the hold. Some of those sends were deleted since, or this
						version of Hephaestus cannot show them.
					</AlertDescription>
				</Alert>
			)}
		</div>
	);
}

function OutcomeCounts({ counts }: { counts: RestoreOutcomeCount[] }) {
	if (counts.length === 0) {
		return null;
	}
	return (
		<dl className="flex flex-wrap gap-x-6 gap-y-2">
			{counts.map(({ outcome, sends }) => (
				<div key={outcome} className="flex items-center gap-2">
					<dt>
						<StatusBadge def={definitionFor(RESTORE_OUTCOME_DEFS, outcome)} />
					</dt>
					<dd className="text-sm font-medium tabular-nums">{sends}</dd>
				</div>
			))}
		</dl>
	);
}

function HeldSends({ state }: { state: Extract<RestoreBarrierCardState, { status: "ready" }> }) {
	const headingId = useId();
	const { sends } = state.barrier;
	return (
		<div className="flex flex-col gap-2">
			<h3 id={headingId} className="text-sm font-medium">
				Held sends
			</h3>
			{sends.length === 0 ? (
				<p className="text-sm text-muted-foreground">No held send is listed.</p>
			) : (
				<Table aria-labelledby={headingId}>
					<TableHeader>
						<TableRow>
							<TableHead>Send</TableHead>
							<TableHead>Workspace</TableHead>
							<TableHead>Check</TableHead>
							<TableHead>Created</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{sends.map((send) => (
							<HeldSendRow key={send.id} send={send} />
						))}
					</TableBody>
					{state.isLoadingMore && (
						<TableRowsSkeleton columns={SEND_COLUMNS} rows={LOADING_MORE_ROWS} continues />
					)}
				</Table>
			)}
			<InfiniteListEnd
				hasMore={state.hasMore}
				isLoadingMore={state.isLoadingMore}
				isRefreshing={state.isRefreshing}
				loadMoreError={state.loadMoreError}
				onLoadMore={state.onLoadMore}
				moreLabel="Show more sends"
				failedLabel="We could not load more sends."
			/>
		</div>
	);
}

function HeldSendRow({ send }: { send: RestoreSend }) {
	const def = definitionFor(RESTORE_OUTCOME_DEFS, send.outcome);
	return (
		<TableRow>
			<TableCell>{definitionFor(RESTORE_SEND_KIND_LABELS, send.kind, "Other send")}</TableCell>
			<TableCell>
				{send.workspaceSlug ?? <span className="text-muted-foreground">Not shown</span>}
			</TableCell>
			<TableCell>
				<div className="flex flex-col items-start gap-1">
					<StatusBadge def={def} title={def.description} />
					{send.reason !== undefined && (
						<span className="text-xs text-muted-foreground">{send.reason}</span>
					)}
				</div>
			</TableCell>
			<TableCell>
				<RelativeTime value={send.createdAt} />
			</TableCell>
		</TableRow>
	);
}

function StopOutcome({ outcome }: { outcome: RestoreStopOutcome }) {
	switch (outcome.status) {
		case "changed": {
			return (
				<Alert variant="warning">
					<AlertTitle>The held sends changed</AlertTitle>
					<AlertDescription>
						The hold ended, or a new restore started, after you loaded this list. Nothing was
						stopped. Check the list again before you stop the checks.
					</AlertDescription>
				</Alert>
			);
		}
		case "unavailable": {
			return (
				<Alert variant="destructive">
					<AlertTitle>Nothing was stopped</AlertTitle>
					<AlertDescription>
						Hephaestus could not record the stop, so it changed nothing. Try again in a moment.
					</AlertDescription>
				</Alert>
			);
		}
		case "stopped": {
			if (outcome.stillPending > 0) {
				return (
					<Alert variant="warning">
						<AlertTitle>
							{sendsLabel(outcome.stillPending)} still{" "}
							{outcome.stillPending === 1 ? "waits" : "wait"} for a check
						</AlertTitle>
						<AlertDescription>
							A send was on its way when you stopped the checks, so its check goes on. Stop the
							checks again after it ends.
						</AlertDescription>
					</Alert>
				);
			}
			return (
				<Alert variant="success">
					<AlertTitle>Checks stopped</AlertTitle>
					<AlertDescription>
						{outcome.stopped === 0
							? "No check was left to stop."
							: `${sendsLabel(outcome.stopped)} will not be sent. ${outcome.stopped === 1 ? "It stays" : "They stay"} listed as not proven.`}
					</AlertDescription>
				</Alert>
			);
		}
	}
}
