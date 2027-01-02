import { useMutation } from "@tanstack/react-query";
import { useEffect, useRef } from "react";
import { getPracticeTrialOptions } from "@/api/@tanstack/react-query.gen";
import { startPracticeTrial } from "@/api/sdk.gen";
import type { WorkspaceWorkflowTestProps } from "@/areas/learning/catalog/adoption/admin/WorkspaceWorkflowTest";
import { isActiveReview } from "@/domain/reviews/review-status-defs";
import { problemDetailOf, problemIsRetryable } from "@/lib/problem-detail";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";
import { useRefreshPractices } from "./-refresh-practices";

export function useWorkflowTest(
	workspaceSlug: string,
	practiceSlug: string,
	practiceVersionId: string | undefined,
	lastTrialId?: string,
): Omit<WorkspaceWorkflowTestProps, "itemKind"> {
	const refresh = useRefreshPractices(workspaceSlug);
	const start = useMutation({
		gcTime: 0,
		mutationFn: async ({
			itemUrl,
			key,
			versionId,
		}: {
			itemUrl: string;
			key: string;
			versionId: string;
		}) => {
			const { data } = await startPracticeTrial({
				path: { workspaceSlug },
				headers: { "Idempotency-Key": key },
				body: { practiceSlug, practiceVersionId: versionId, itemUrl },
				throwOnError: true,
			});
			return data;
		},
	});
	const sameVersion = start.variables?.versionId === practiceVersionId;
	const trialId = sameVersion ? start.data?.id : lastTrialId;
	const read = useEvidenceRead({
		...getPracticeTrialOptions({ path: { workspaceSlug, trialId: trialId ?? "" } }),
		enabled: trialId !== undefined,
		refetchInterval: ({ state }) =>
			state.status !== "error" && state.data && isActiveReview(state.data.status) ? 3000 : false,
	});
	const trial = read.status === "ready" ? read.data : undefined;
	const result = read.status === "ready" ? { status: read.status, trial: read.data } : read;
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
		result: trialId === undefined ? undefined : result,
		onStart: (itemUrl) => {
			if (practiceVersionId === undefined) {
				return;
			}
			const retry =
				sameVersion &&
				start.isError &&
				problemIsRetryable(start.error) &&
				start.variables.itemUrl === itemUrl;
			start.mutate({
				itemUrl,
				versionId: practiceVersionId,
				key: retry ? start.variables.key : crypto.randomUUID(),
			});
		},
	};
}
