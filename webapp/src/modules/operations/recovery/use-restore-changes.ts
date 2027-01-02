import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	adminConfirmRestoreHoldMutation,
	adminStopRestoreChecksMutation,
	adminHoldRestoreSendsMutation,
} from "@/api/@tanstack/react-query.gen";
import { readRetry } from "@/lib/panel-state";
import {
	problemDetailOf,
	problemIsRetryable,
	stepUpChallengeOf,
	type StepUpChallenge,
	problemStatusOf,
} from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import type {
	RestoreBarrierCardProps,
	RestoreBarrierCardState,
	RestoreChange,
	RestoreChangeOutcome,
} from "@/modules/operations/recovery/RestoreBarrierCard";
import { useRestoreBarrier } from "@/modules/operations/recovery/use-restore-barrier";

export function useRestoreChanges(
	setChallenge: (challenge: StepUpChallenge) => void,
): RestoreBarrierCardProps {
	const queryClient = useQueryClient();
	// Read on open, after a stop or hold, and on Refresh.
	const { barrierOptions, barrierQuery } = useRestoreBarrier();
	const retryBarrier = readRetry(barrierQuery);
	const barrier =
		barrierQuery.isError && !problemIsRetryable(barrierQuery.error) ? undefined : barrierQuery.data;
	let restoreBarrier: RestoreBarrierCardState = { status: "loading" };
	if (barrier !== undefined) {
		restoreBarrier = {
			status: "ready",
			barrier,
			isRefreshing: barrierQuery.isFetching,
			refreshFailure: barrierQuery.isError
				? { error: barrierQuery.error, ...retryBarrier }
				: undefined,
		};
	} else if (barrierQuery.isError) {
		restoreBarrier = { status: "error", error: barrierQuery.error, ...retryBarrier };
	}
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
				{
					hold: "We could not hold sends again. Try again.",
					stop: "We could not stop the checks. Try again.",
					confirm: "We could not release the hold. Refresh the list and try again.",
				}[action],
			),
		);
	}
	const confirmRestoreMutation = useMutation({
		...adminConfirmRestoreHoldMutation(),
		onSuccess: rereadBarrier,
		onError: (error) => barrierFailed("confirm", error),
	});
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

	return {
		state: restoreBarrier,
		outcome: barrierOutcome,
		pending: stopMutation.isPending || holdMutation.isPending || confirmRestoreMutation.isPending,
		onRefresh: () => {
			void barrierQuery.refetch();
		},
		onConfirm: (change) => {
			setBarrierOutcome(undefined);
			const { heldSince } = change;
			if (change.action === "confirm") {
				confirmRestoreMutation.mutate({ body: { heldSince } });
			} else if (change.action === "hold") {
				holdMutation.mutate({ body: { heldSince, liftedAt: change.liftedAt } });
			} else {
				stopMutation.mutate({ body: { heldSince } });
			}
		},
	};
}
