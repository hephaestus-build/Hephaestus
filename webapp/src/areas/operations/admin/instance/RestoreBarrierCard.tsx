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
import { formatNumber } from "@/lib/numbers";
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

/** Keep the timestamps the admin saw when opening the dialog, even if a refresh finishes before confirmation. */
export type RestoreChange =
	| { action: "stop"; heldSince: string }
	| { action: "hold"; heldSince: string; liftedAt: string };

export type RestoreChangeOutcome =
	| { status: "stopped"; stopped: number; stillPending: number }
	| { status: "held"; marked: number }
	| { status: "changed" | "unavailable"; action: RestoreChange["action"] };

export interface RestoreBarrierCardProps {
	state: RestoreBarrierCardState;
	outcome?: RestoreChangeOutcome;
	pending: boolean;
	onRefresh: () => void;
	onConfirm: (change: RestoreChange) => void;
}

const SEND_COLUMNS = ["w-40", "w-28", "w-32", "w-20"] as const;

function sendsLabel(count: number): string {
	return count === 1 ? "1 send" : `${formatNumber(count)} sends`;
}

/**
 * The sends that a database restore held, for an instance admin: what each check found, and how to stop the checks
 * or hold sends again. Instance console only: a restore holds the sends of every workspace.
 */
export function RestoreBarrierCard({
	state,
	outcome,
	pending,
	onRefresh,
	onConfirm,
}: RestoreBarrierCardProps) {
	return (
		<Card>
			<CardHeader>
				<CardTitle className="flex items-center gap-2">
					<ArchiveRestore className="size-4 text-muted-foreground" aria-hidden />
					Sends held after a restore
				</CardTitle>
				<CardDescription>
					After a restore, Hephaestus holds every send that was on its way. Where GitHub, GitLab or
					Slack can tell, it asks them what already went out.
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
						retrySubject="held sends"
						pending={state.pending}
						onRetry={state.onRetry}
					/>
				)}
				{state.status === "ready" && (
					<ReadyBarrier state={state} outcome={outcome} pending={pending} onConfirm={onConfirm} />
				)}
			</CardContent>
		</Card>
	);
}

function ReadyBarrier({
	state,
	outcome,
	pending,
	onConfirm,
}: Omit<RestoreBarrierCardProps, "state" | "onRefresh"> & {
	state: Extract<RestoreBarrierCardState, { status: "ready" }>;
}) {
	const { barrier } = state;
	const { heldSince, liftedAt } = barrier;
	const [confirming, setConfirming] = useState<RestoreChange | null>(null);
	return (
		<div className="flex flex-col gap-4">
			{state.refreshFailure !== undefined && (
				<QueryErrorAlert
					title="This list may be out of date"
					retrySubject="held sends"
					{...state.refreshFailure}
				/>
			)}
			<AlertRegion>{outcome !== undefined && <ChangeOutcome outcome={outcome} />}</AlertRegion>
			{barrier.state === "NONE" ? (
				<p className="text-sm text-muted-foreground">No restore has held sends on this server.</p>
			) : (
				<>
					<BarrierSummary barrier={barrier} />
					{barrier.state === "UP" && heldSince !== undefined && (
						<div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border p-3">
							<p className="text-sm text-muted-foreground">
								If GitHub, GitLab or Slack cannot answer, you can stop the checks that still wait.
							</p>
							<Button
								type="button"
								variant="destructive-outline"
								pending={pending}
								onClick={() => setConfirming({ action: "stop", heldSince })}
							>
								{pending ? "Stopping…" : "Stop the checks…"}
							</Button>
						</div>
					)}
					{barrier.state === "LIFTED" && heldSince !== undefined && liftedAt !== undefined && (
						<div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border p-3">
							<p className="text-sm text-muted-foreground">
								You can start a new hold for sends that are still on their way.
							</p>
							<Button
								type="button"
								variant="outline"
								pending={pending}
								onClick={() => setConfirming({ action: "hold", heldSince, liftedAt })}
							>
								{pending ? "Starting hold…" : "Hold sends again…"}
							</Button>
						</div>
					)}
					<HeldSends state={state} />
				</>
			)}
			<ConfirmDialog
				subject={confirming}
				title={({ action }) => (action === "hold" ? "Hold sends again?" : "Stop the checks?")}
				description={({ action }) =>
					action === "hold"
						? "Hephaestus will hold sends across every workspace from now until the new checks end. Emails that wait to go out now will not be sent. Sends whose checks you stopped stay stopped."
						: "Hephaestus will not carry out a send whose check you stop. Each stopped send stays listed as not proven. You can hold sends again later. This does not restart a stopped send."
				}
				confirmLabel={({ action }) => (action === "hold" ? "Hold sends again" : "Stop the checks")}
				confirmVariant={({ action }) => (action === "hold" ? "default" : "destructive")}
				onConfirm={onConfirm}
				onClose={() => setConfirming(null)}
			/>
		</div>
	);
}

function BarrierSummary({ barrier }: { barrier: RestoreBarrierView }) {
	if (barrier.state === "UP") {
		return (
			<div className="flex flex-col gap-3">
				<div className="text-sm">
					Holding sends since <RelativeTime value={barrier.heldSince} />. Where a send needs a
					check, the check decides whether it can still go out. None goes out before the hold ends.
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
					<dd className="text-sm font-medium tabular-nums">{formatNumber(sends)}</dd>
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
					<StatusBadge def={def} />
					<span className="max-w-xs text-xs whitespace-normal text-muted-foreground">
						{def.description}
					</span>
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

function ChangeOutcome({ outcome }: { outcome: RestoreChangeOutcome }) {
	switch (outcome.status) {
		case "held": {
			return (
				<Alert variant="success">
					<AlertTitle>New hold started</AlertTitle>
					<AlertDescription>
						{outcome.marked === 0
							? "There were no sends to hold."
							: `Hephaestus held ${sendsLabel(outcome.marked)}.`}
					</AlertDescription>
				</Alert>
			);
		}
		case "changed": {
			return (
				<Alert variant="warning">
					<AlertTitle>The held sends changed</AlertTitle>
					<AlertDescription>
						{outcome.action === "hold" ? "No new hold started." : "Nothing was stopped."} Review the
						list before you try again.
					</AlertDescription>
				</Alert>
			);
		}
		case "unavailable": {
			return (
				<Alert variant="destructive">
					<AlertTitle>
						{outcome.action === "hold" ? "No new hold started" : "Nothing was stopped"}
					</AlertTitle>
					<AlertDescription>
						Hephaestus could not record the change. Try again in a moment.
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
							: `${sendsLabel(outcome.stopped)} will not be carried out. ${outcome.stopped === 1 ? "It stays" : "They stay"} listed as not proven.`}
					</AlertDescription>
				</Alert>
			);
		}
	}
}
