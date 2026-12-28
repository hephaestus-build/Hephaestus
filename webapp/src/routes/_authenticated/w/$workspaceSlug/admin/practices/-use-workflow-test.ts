import { useMutation, useQueries } from "@tanstack/react-query";
import { useEffect, useRef } from "react";
import { getPracticeTrialOptions } from "@/api/@tanstack/react-query.gen";
import { startPracticeTrial } from "@/api/sdk.gen";
import type { Trial } from "@/api/types.gen";
import type { WorkspaceWorkflowTestProps } from "@/areas/practices/admin/practices/WorkspaceWorkflowTest";
import { isActiveReview } from "@/components/practice-vocabulary/review-status-defs";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, problemIsRetryable } from "@/lib/problem-detail";
import { useRefreshPractices } from "./-refresh-practices";

export function useWorkflowTest(
	workspaceSlug: string,
	practiceSlug: string,
	practiceVersionId: string | undefined,
	lastTrialId?: string,
): WorkspaceWorkflowTestProps {
	const refresh = useRefreshPractices(workspaceSlug);
	const start = useMutation({
		gcTime: 0,
		mutationFn: async ({
			item,
			key,
			versionId,
		}: {
			item: { itemUrl: string } | { itemId: string };
			key: string;
			versionId: string;
		}) => {
			const { data } = await startPracticeTrial({
				path: { workspaceSlug },
				headers: { "Idempotency-Key": key },
				body: { practiceSlug, practiceVersionId: versionId, ...item },
				throwOnError: true,
			});
			return data;
		},
	});
	const sameVersion = start.variables?.versionId === practiceVersionId;
	const trialId = sameVersion ? start.data?.id : lastTrialId;
	const [result] = useQueries({
		queries: (trialId === undefined ? [] : [trialId]).map((id) => ({
			...getPracticeTrialOptions({ path: { workspaceSlug, trialId: id } }),
			staleTime: 0,
			gcTime: 0,
			refetchInterval: ({ state }: { state: { data: Trial | undefined; status: string } }) =>
				state.status !== "error" && state.data && isActiveReview(state.data.status) ? 3000 : false,
		})),
	});
	const trial = result?.isSuccess === true ? result.data : undefined;
	const running = useRef<string>(undefined);
	const refreshed = useRef<string>(undefined);
	useEffect(() => {
		if (!trial) {
			return;
		}
		if (isActiveReview(trial.status)) {
			running.current = trial.id;
			return;
		}
		if (
			(trial.id === start.data?.id || trial.id === running.current) &&
			refreshed.current !== trial.id
		) {
			refreshed.current = trial.id;
			void refresh();
		}
	}, [trial, start.data?.id, refresh]);
	return {
		pending: start.isPending,
		refusal: sameVersion && start.isError ? problemDetailOf(start.error) : undefined,
		result: result && panelState(result, (data) => ({ status: "ready" as const, trial: data })),
		onStart: (source) => {
			const item = typeof source === "string" ? { itemUrl: source } : source;
			if (practiceVersionId === undefined) {
				return;
			}
			const retry =
				sameVersion &&
				start.isError &&
				problemIsRetryable(start.error) &&
				("itemUrl" in item
					? "itemUrl" in start.variables.item && start.variables.item.itemUrl === item.itemUrl
					: "itemId" in start.variables.item && start.variables.item.itemId === item.itemId);
			start.mutate({
				item,
				versionId: practiceVersionId,
				key: retry ? start.variables.key : crypto.randomUUID(),
			});
		},
	};
}
