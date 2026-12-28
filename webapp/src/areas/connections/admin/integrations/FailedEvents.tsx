import { CircleCheckIcon, CircleXIcon, RotateCcwIcon, TriangleAlertIcon } from "lucide-react";
import { useId } from "react";

import type { FailedEvent } from "@/api/types.gen";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { LoadMore, LOADING_MORE_ROWS } from "@/components/patterns/results/LoadMore";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor, type StatusDefs } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Button } from "@/components/ui/button";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { useNow } from "@/hooks/use-now";
import type { PanelState } from "@/lib/panel-state";
import { getProviderLabel } from "@/lib/provider/provider-labels";
import type { MorePages } from "@/runtime/tanstack-query/infinite-list";

const STATUS_DEFS = {
	failed: {
		label: "Failed",
		icon: CircleXIcon,
		badgeVariant: "destructive",
		description: "Hephaestus stopped trying to handle this event.",
	},
	failedAgain: {
		label: "Failed again",
		icon: TriangleAlertIcon,
		badgeVariant: "destructive",
		description: "Hephaestus stopped trying to handle this event after a replay too.",
	},
	replayed: {
		label: "Replayed",
		icon: RotateCcwIcon,
		badgeVariant: "secondary",
		description:
			"Hephaestus handles this event again. The status changes if the event fails again.",
	},
} satisfies StatusDefs<string>;

/** A replay answers with the old failure and its own time, so the later of the two is the current fact. */
function statusOf({ failedAt, replayedAt }: FailedEvent): keyof typeof STATUS_DEFS {
	if (replayedAt === undefined) {
		return "failed";
	}
	return replayedAt > failedAt ? "replayed" : "failedAgain";
}

const SKELETON_COLUMNS = ["w-28", "w-40", "w-24", "w-24", "w-28", "w-20"];

export interface FailedEventsProps {
	/** The failed events, and the events replayed on this page. */
	state: PanelState<{ events: FailedEvent[] } & MorePages>;
	/** The events whose replay request has no answer yet. */
	replaying: ReadonlySet<number>;
	onReplay: (event: FailedEvent) => void;
	/** Shows just the error type in the instance console. */
	showErrorClass?: boolean;
}

/** The events from connected tools that Hephaestus stopped trying to handle, each with its replay. */
export function FailedEvents({
	state,
	replaying,
	onReplay,
	showErrorClass = false,
}: FailedEventsProps) {
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title="We could not load failed events"
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	if (state.status === "loading") {
		return (
			<Table bordered aria-label="Failed events" aria-busy>
				<FailedEventsHeader showErrorClass={showErrorClass} />
				<TableSkeleton columns={SKELETON_COLUMNS} />
			</Table>
		);
	}
	const { events, refreshFailure, ...more } = state;
	return (
		<div className="space-y-4">
			{refreshFailure !== undefined && (
				<QueryErrorAlert title="Failed events may be out of date" {...refreshFailure} />
			)}
			{events.length === 0 ? (
				<EmptyState
					icon={<CircleCheckIcon />}
					title="No failed events"
					headingLevel={2}
					description="Events appear here when Hephaestus stops retrying them."
				/>
			) : (
				<>
					<p className="max-w-prose text-sm text-muted-foreground">
						A replay handles the stored event again, without the steps that already finished. It
						does not undo later events. If the cause is still there, the event fails again. By
						default, Hephaestus deletes a failed event 30 days after it failed.
					</p>
					<Table bordered aria-label="Failed events" aria-busy={more.isLoadingMore || undefined}>
						<FailedEventsHeader showErrorClass={showErrorClass} />
						<TableBody>
							{events.map((event) => (
								<FailedEventRow
									key={event.id}
									event={event}
									showErrorClass={showErrorClass}
									replaying={replaying.has(event.id)}
									onReplay={() => onReplay(event)}
								/>
							))}
						</TableBody>
						{more.isLoadingMore && (
							<TableSkeleton columns={SKELETON_COLUMNS} rows={LOADING_MORE_ROWS} continues />
						)}
					</Table>
					<LoadMore {...more} items="more failed events" />
				</>
			)}
		</div>
	);
}

function FailedEventsHeader({ showErrorClass }: { showErrorClass: boolean }) {
	return (
		<TableHeader>
			<TableRow>
				<TableHead scope="col">Event</TableHead>
				<TableHead scope="col">{showErrorClass ? "Error type" : "Problem"}</TableHead>
				<TableHead scope="col">Received</TableHead>
				<TableHead scope="col">Failed</TableHead>
				<TableHead scope="col">Status</TableHead>
				<TableHead scope="col">
					<span className="sr-only">Actions</span>
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

function FailedEventRow({
	event,
	showErrorClass,
	replaying,
	onReplay,
}: {
	event: FailedEvent;
	showErrorClass: boolean;
	replaying: boolean;
	onReplay: () => void;
}) {
	const statusId = useId();
	const replayRef = useFocusOnLeave(statusId);
	const ProviderIcon = getProviderIcon(event.provider);
	const providerName = getProviderLabel(event.provider, "Another provider");
	const status = statusOf(event);
	const now = useNow();
	const waitsForProvider =
		status === "replayed" &&
		event.earliestRetryAt !== undefined &&
		event.earliestRetryAt.getTime() > now;
	return (
		<TableRow>
			<TableCell>
				<span className="flex items-center gap-2 whitespace-nowrap">
					<ProviderIcon className="size-4 shrink-0" aria-hidden />
					<span>
						<span className="font-medium">{providerName}</span>{" "}
						<span className="text-muted-foreground tabular-nums">event {event.id}</span>
					</span>
				</span>
			</TableCell>
			<TableCell className="text-sm">
				{!showErrorClass && <p>{problemOf(event.errorClass)}</p>}
				<code className="text-xs break-all">{errorTypeOf(event.errorClass)}</code>
			</TableCell>
			<TableCell className="whitespace-nowrap">
				<RelativeTime value={event.receivedAt} />
			</TableCell>
			<TableCell className="whitespace-nowrap">
				<RelativeTime value={event.failedAt} />
			</TableCell>
			<TableCell>
				<div id={statusId} tabIndex={-1}>
					<StatusBadge def={definitionFor(STATUS_DEFS, status)} />
					{status !== "failed" && (
						<div className="mt-1 text-xs text-muted-foreground">
							{status === "failedAgain" && "Replayed "}
							<RelativeTime value={event.replayedAt} />
						</div>
					)}
					{waitsForProvider && (
						<div className="mt-1 max-w-48 text-xs whitespace-normal text-muted-foreground">
							{providerName} limits requests. Hephaestus tries again{" "}
							<RelativeTime value={event.earliestRetryAt} upcoming />.
						</div>
					)}
				</div>
			</TableCell>
			<TableCell className="text-right">
				{status !== "replayed" && (
					<Button
						ref={replayRef}
						variant="outline"
						size="sm"
						pending={replaying}
						onClick={onReplay}
					>
						{replaying ? "Replaying…" : "Replay"} <span className="sr-only">event {event.id}</span>
					</Button>
				)}
			</TableCell>
		</TableRow>
	);
}

/** The class without its package. The server log writes the full name. */
function errorTypeOf(errorClass: string): string {
	return errorClass.slice(errorClass.lastIndexOf(".") + 1);
}

function problemOf(errorClass: string): string {
	switch (errorTypeOf(errorClass)) {
		case "HandlerTimeoutException": {
			return "Timed out";
		}
		case "MismatchedInputException": {
			return "Could not read the event";
		}
		default: {
			return "Could not handle the event";
		}
	}
}
