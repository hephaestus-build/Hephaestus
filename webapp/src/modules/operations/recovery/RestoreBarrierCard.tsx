import { ArchiveRestore, RefreshCw } from "lucide-react";
import { type RefCallback, useId, useRef, useState } from "react";
import { toolSource } from "@/domain/integrations/tools";

import type { RestoreBarrier, RestoreHeldSends, RestoreOutcomeCount } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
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
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { formatNumber } from "@/lib/numbers";
import type { PanelState } from "@/lib/panel-state";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

import { RESTORE_OUTCOME_DEFS, restoreSendLabel } from "./restore-barrier-defs";

const githubName = toolSource("GITHUB").name;
const gitlabName = toolSource("GITLAB").name;
const slackName = toolSource("SLACK").name;

export type RestoreBarrierCardState = PanelState<
	{ barrier: RestoreBarrier } & Pick<MorePages, "isRefreshing" | "refreshFailure">
>;

/** Keep the timestamps the admin saw when opening the dialog, even if a refresh finishes before confirmation. */
export type RestoreChange =
	| { action: "stop" | "confirm"; heldSince: string }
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

const CONFIRMATIONS = {
	hold: {
		label: "Hold sends again",
		description:
			"Hephaestus will pause sends, new reviews and model calls in every organization until an instance admin releases the hold. Emails that wait to go out now will not be sent. Sends whose checks you stopped stay stopped.",
		failure: "No new hold started",
	},
	stop: {
		label: "Stop the checks",
		description:
			"This stops the checks of every organization. Hephaestus will not carry out a send whose check you stop. Each stopped send stays listed as not proven. The hold stays in place. This does not restart a stopped send.",
		failure: "Nothing was stopped",
	},
	confirm: {
		label: "Release the hold",
		description:
			"Hephaestus can resume sends, reviews and model calls in every organization. Sends marked as not proven stay stopped. Release the hold only after you verify the recovery.",
		failure: "The hold could not be released",
	},
} as const;

function sendsLabel(count: number): string {
	return count === 1 ? "1 send" : `${formatNumber(count)} sends`;
}

/**
 * The sends that a database restore held, for an instance admin: what each check found, and how to stop the checks
 * or hold sends again. Instance console only: a restore holds the sends of every organization. The admin sees how many
 * sends each one has, not what they say or who gets them.
 */
export function RestoreBarrierCard({
	state,
	outcome,
	pending,
	onRefresh,
	onConfirm,
}: RestoreBarrierCardProps) {
	const headingRef = useRef<HTMLHeadingElement>(null);
	// Each change replaces the button that asked for it.
	const actionRef = useFocusOnLeave(headingRef);
	return (
		<Card>
			<CardHeader>
				<CardTitle
					className="flex items-center gap-2"
					render={
						<h2 ref={headingRef} tabIndex={-1}>
							<ArchiveRestore className="size-4 text-muted-foreground" aria-hidden />
							Sends held after a restore
						</h2>
					}
				/>
				<CardDescription>
					After a restore, Hephaestus pauses delivery, new reviews and model calls. It checks with{" "}
					{githubName}, {gitlabName}, and {slackName} to avoid sending duplicates.
				</CardDescription>
				{state.status === "ready" && (
					<CardAction>
						<Button
							type="button"
							variant="ghost"
							size="sm"
							pending={state.isRefreshing}
							onClick={onRefresh}
						>
							<RefreshCw data-icon="inline-start" aria-hidden />
							{state.isRefreshing === true ? "Refreshing…" : "Refresh"}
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
					<ReadyBarrier
						state={state}
						outcome={outcome}
						pending={pending}
						actionRef={actionRef}
						onConfirm={onConfirm}
					/>
				)}
			</CardContent>
		</Card>
	);
}

function ReadyBarrier({
	state,
	outcome,
	pending,
	actionRef,
	onConfirm,
}: Omit<RestoreBarrierCardProps, "state" | "onRefresh"> & {
	actionRef: RefCallback<HTMLElement>;
	state: Extract<RestoreBarrierCardState, { status: "ready" }>;
}) {
	const { barrier } = state;
	const { heldSince, liftedAt } = barrier;
	const checksPending = barrier.counts.some(
		(count) => count.outcome === "PENDING" && count.sends > 0,
	);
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
				<p className="text-sm text-muted-foreground">No messages held after a restore.</p>
			) : (
				<>
					<BarrierSummary barrier={barrier} />
					{barrier.state === "UP" && heldSince !== undefined && checksPending && (
						<div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border p-3">
							<p className="text-sm text-muted-foreground">
								If {githubName}, {gitlabName}, or {slackName} cannot respond, you can stop the
								pending checks.
							</p>
							<Button
								ref={actionRef}
								type="button"
								variant="destructive-outline"
								pending={pending}
								onClick={() => setConfirming({ action: "stop", heldSince })}
							>
								{pending ? "Stopping…" : "Stop the checks…"}
							</Button>
						</div>
					)}
					{barrier.state === "UP" && heldSince !== undefined && !checksPending && (
						<div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border p-3">
							<p className="text-sm text-muted-foreground">
								The checks of every organization have ended. The hold stays in place until an
								instance admin releases it.
							</p>
							<Button
								ref={actionRef}
								type="button"
								pending={pending || state.isRefreshing === true}
								disabled={state.refreshFailure !== undefined}
								onClick={() => setConfirming({ action: "confirm", heldSince })}
							>
								{pending ? "Releasing…" : "Release the hold…"}
							</Button>
						</div>
					)}
					{barrier.state === "LIFTED" && heldSince !== undefined && liftedAt !== undefined && (
						<div className="flex flex-wrap items-center justify-between gap-3 rounded-lg border p-3">
							<p className="text-sm text-muted-foreground">
								You can pause delivery again for messages still in progress.
							</p>
							<Button
								ref={actionRef}
								type="button"
								variant="outline"
								pending={pending}
								onClick={() => setConfirming({ action: "hold", heldSince, liftedAt })}
							>
								{pending ? "Starting hold…" : "Hold sends again…"}
							</Button>
						</div>
					)}
					<HeldSends held={barrier.organizations} />
				</>
			)}
			<ConfirmDialog
				subject={confirming}
				title={({ action }) => `${CONFIRMATIONS[action].label}?`}
				description={({ action }) => CONFIRMATIONS[action].description}
				confirmLabel={({ action }) => CONFIRMATIONS[action].label}
				confirmVariant={({ action }) => (action === "stop" ? "destructive" : "default")}
				onConfirm={onConfirm}
				onClose={() => setConfirming(null)}
			/>
		</div>
	);
}

function BarrierSummary({ barrier }: { barrier: RestoreBarrier }) {
	if (barrier.state === "UP") {
		return (
			<div className="flex flex-col gap-3">
				<div className="text-sm">
					Holding sends since <RelativeTime value={barrier.heldSince} />. Where a send needs a
					check, the check decides whether it can still go out. None goes out before the hold ends.
				</div>
				<p className="text-sm">Account security emails waiting: {barrier.waitingSecurityEmails}</p>
				<p className="text-sm">Emails that expired during recovery: {barrier.expiredEmails}</p>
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
			<p className="text-sm">Emails that expired during recovery: {barrier.expiredEmails}</p>
			<OutcomeCounts counts={barrier.liftCounts ?? barrier.counts} />
			{barrier.someNotListed && (
				<Alert variant="warning">
					<AlertTitle>Some sends are no longer listed</AlertTitle>
					<AlertDescription>
						The counts are from the end of the hold. Some of those sends were deleted since.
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

function HeldSends({ held }: { held: RestoreHeldSends[] }) {
	const headingId = useId();
	return (
		<div className="flex flex-col gap-2">
			<h3 id={headingId} className="text-sm font-medium">
				Held sends by organization
			</h3>
			{held.length === 0 ? (
				<p className="text-sm text-muted-foreground">No held send is listed.</p>
			) : (
				<Table aria-labelledby={headingId}>
					<TableHeader>
						<TableRow>
							<TableHead>Organization</TableHead>
							<TableHead>Send</TableHead>
							<TableHead>Check</TableHead>
							<TableHead className="text-end">Number</TableHead>
						</TableRow>
					</TableHeader>
					<TableBody>
						{held.map((sends) => (
							<HeldSendsRow
								key={[sends.organization, sends.kind, sends.operation, sends.outcome].join(" ")}
								held={sends}
							/>
						))}
					</TableBody>
				</Table>
			)}
		</div>
	);
}

function HeldSendsRow({ held }: { held: RestoreHeldSends }) {
	const def = definitionFor(RESTORE_OUTCOME_DEFS, held.outcome);
	return (
		<TableRow>
			<TableCell>{held.organization}</TableCell>
			<TableCell>{restoreSendLabel(held)}</TableCell>
			<TableCell>
				<div className="flex flex-col items-start gap-1">
					<StatusBadge def={def} />
					<span className="max-w-xs text-xs whitespace-normal text-muted-foreground">
						{def.description}
					</span>
				</div>
			</TableCell>
			<TableCell className="text-end tabular-nums">{formatNumber(held.sends)}</TableCell>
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
						{CONFIRMATIONS[outcome.action].failure}. Review the list before you try again.
					</AlertDescription>
				</Alert>
			);
		}
		case "unavailable": {
			return (
				<Alert variant="destructive">
					<AlertTitle>{CONFIRMATIONS[outcome.action].failure}</AlertTitle>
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
							A check of a send that is on its way goes on, and one stop does not end a very long
							list. Stop the checks again in a moment.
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
