import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	adminGetRestoreBarrierInfiniteOptions,
	adminGetSilentModeOptions,
	adminHoldRestoreSendsMutation,
	adminStopRestoreChecksMutation,
	adminUpdateSilentModeMutation,
} from "@/api/@tanstack/react-query.gen";
import type { RestoreBarrier, SilentMode } from "@/api/types.gen";
import {
	RestoreBarrierCard,
	type RestoreBarrierView,
	type RestoreChange,
	type RestoreChangeOutcome,
} from "@/areas/delivery/admin/instance/RestoreBarrierCard";
import { SilentModeCard } from "@/areas/delivery/admin/instance/SilentModeCard";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { asDate } from "@/lib/dates";
import { readRetry } from "@/lib/panel-state";
import {
	problemDetailOf,
	problemIsRetryable,
	problemStatusOf,
	stepUpChallengeOf,
	type StepUpChallenge,
} from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useAuth } from "@/runtime/auth/AuthContext";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const RESTORE_SENDS_PAGE = 50;

/** The entity tag of silent mode has no order, so the time of the change tells which state is newer. */
function changedLater(read: SilentMode | undefined, saved: SilentMode) {
	const readAt = asDate(read?.changedAt);
	const savedAt = asDate(saved.changedAt);
	return readAt !== undefined && savedAt !== undefined && readAt > savedAt;
}

/** The barrier of the first page, with the sends of every loaded page. */
function restoreBarrierView(pages: RestoreBarrier[]): { barrier: RestoreBarrierView } {
	const [first] = pages;
	return {
		barrier: {
			state: first?.state ?? "NONE",
			heldSince: first?.heldSince,
			liftedAt: first?.liftedAt,
			counts: first?.counts ?? [],
			liftCounts: first?.liftCounts,
			someNotListed: first?.someNotListed ?? false,
			sends: pages.flatMap((page) => page.sends.content),
		},
	};
}

export function AdminSilentMode() {
	const { getUserId } = useAuth();
	const queryClient = useQueryClient();
	const silentModeOptions = adminGetSilentModeOptions();
	const silentModeQuery = useQuery(silentModeOptions);
	useQueryReadRefusal(silentModeOptions.queryKey, silentModeQuery.isError, silentModeQuery.error);
	const refreshSilentMode = async () =>
		queryClient.invalidateQueries({ queryKey: silentModeOptions.queryKey });

	// Some changes ask for a recent sign-in; the refusal opens that ask instead of a toast.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const silentModeMutation = useMutation({
		...adminUpdateSilentModeMutation(),
		onSuccess: (data) => {
			// The answer of the write is the confirmed state, also when the read after it fails or hangs. A read that is
			// refused by the time the change returns stays refused, and a read of a later change stays.
			const readError = queryClient.getQueryState(silentModeOptions.queryKey)?.error;
			const read = queryClient.getQueryData(silentModeOptions.queryKey);
			const later = changedLater(read, data);
			if (!later && (readError == null || problemIsRetryable(readError))) {
				queryClient.setQueryData(silentModeOptions.queryKey, data);
			}
			if (later && read?.engaged !== data.engaged) {
				toast.info("Silent mode changed again after you saved it. Check the current state.");
			} else {
				toast.success(
					data.engaged
						? "Silent mode is on. Workspace feedback and messages are withheld."
						: "Silent mode is off. Workspace feedback and messages can go out again.",
				);
			}
			void refreshSilentMode();
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			void refreshSilentMode();
			toast.error(
				problemStatusOf(error) === 412
					? "Silent mode changed. Check the current state, then try again."
					: problemDetailOf(error, "We could not update silent mode. Try again."),
			);
		},
	});

	// Read on open, after a stop or hold, and on Refresh.
	const barrierOptions = adminGetRestoreBarrierInfiniteOptions({
		query: { size: RESTORE_SENDS_PAGE },
	});
	const barrierQuery = useInfiniteQuery({
		...barrierOptions,
		initialPageParam: { query: { cursor: undefined } },
		getNextPageParam: ({ sends }) => nextCursorOf(sends),
	});
	useQueryReadRefusal(barrierOptions.queryKey, barrierQuery.isError, barrierQuery.error);
	const barrierPausedNextPage = usePausedNextPage(
		barrierOptions.queryKey,
		barrierQuery.fetchStatus,
	);
	const restoreBarrier = infiniteListState(barrierQuery, restoreBarrierView, barrierPausedNextPage);
	const [barrierOutcome, setBarrierOutcome] = useState<RestoreChangeOutcome>();
	const rereadBarrier = async () =>
		queryClient.invalidateQueries({ queryKey: barrierOptions.queryKey });
	function barrierFailed(action: RestoreChange["action"], error: unknown) {
		const stepUp = stepUpChallengeOf(error);
		if (stepUp) {
			setChallenge(stepUp);
			return;
		}
		const status = problemStatusOf(error);
		if (status === 409) {
			setBarrierOutcome({ status: "changed", action });
			void rereadBarrier();
			return;
		}
		if (status === 503) {
			setBarrierOutcome({ status: "unavailable", action });
			return;
		}
		toast.error(
			problemDetailOf(
				error,
				action === "hold"
					? "We could not hold sends again. Try again."
					: "We could not stop the checks. Try again.",
			),
		);
	}
	const stopMutation = useMutation({
		...adminStopRestoreChecksMutation(),
		onSuccess: (data) => {
			setBarrierOutcome({ status: "stopped", ...data });
			void rereadBarrier();
		},
		onError: (error) => barrierFailed("stop", error),
	});
	const holdMutation = useMutation({
		...adminHoldRestoreSendsMutation(),
		onSuccess: ({ marked }) => {
			setBarrierOutcome({ status: "held", marked });
			void rereadBarrier();
		},
		onError: (error) => barrierFailed("hold", error),
	});

	const silentMode =
		silentModeQuery.isError && !problemIsRetryable(silentModeQuery.error)
			? undefined
			: silentModeQuery.data;
	// The brake does not wait for the first read, because a read that hangs never fails.
	const body = (
		<div className="space-y-4" id="silent-mode">
			{silentModeQuery.isError ? (
				<QueryErrorAlert
					error={silentModeQuery.error}
					title={
						silentMode === undefined
							? "We could not load silent mode"
							: "We could not verify silent mode"
					}
					retrySubject="silent mode"
					{...readRetry(silentModeQuery)}
				/>
			) : null}
			{silentMode !== undefined ||
			!silentModeQuery.isError ||
			problemIsRetryable(silentModeQuery.error) ? (
				<SilentModeCard
					readerId={getUserId()}
					silentMode={silentMode}
					reading={silentModeQuery.isPending}
					pending={silentModeMutation.isPending}
					releaseDisabled={silentMode === undefined || silentModeQuery.isError}
					onEngage={(reason, onSaved) =>
						silentModeMutation.mutate({ body: { engaged: true, reason } }, { onSuccess: onSaved })
					}
					onRelease={(close) => {
						if (silentMode !== undefined) {
							silentModeMutation.mutate(
								{ headers: { "If-Match": silentMode.etag }, body: { engaged: false } },
								{
									onSuccess: close,
									onError: (error) => {
										if (stepUpChallengeOf(error)) {
											close();
										}
									},
								},
							);
						}
					}}
				/>
			) : null}
		</div>
	);

	return (
		<>
			{body}
			{(restoreBarrier.status === "ready" && restoreBarrier.barrier.state !== "NONE") ||
			restoreBarrier.status === "error" ||
			barrierOutcome !== undefined ? (
				<div id="held-sends">
					<RestoreBarrierCard
						state={restoreBarrier}
						outcome={barrierOutcome}
						pending={stopMutation.isPending || holdMutation.isPending}
						onRefresh={() => {
							void barrierQuery.refetch();
						}}
						onConfirm={(change) => {
							setBarrierOutcome(undefined);
							const { heldSince } = change;
							if (change.action === "hold") {
								holdMutation.mutate({ body: { heldSince, liftedAt: change.liftedAt } });
							} else {
								stopMutation.mutate({ body: { heldSince } });
							}
						}}
					/>
				</div>
			) : null}
			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setChallenge(undefined);
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...confirmAccess}
			/>
		</>
	);
}
