import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	getPracticeTrialOptions,
	listPracticeProposalsOptions,
	listPracticesOptions,
} from "@/api/@tanstack/react-query.gen";
import { activatePracticeDraft, dismissPracticeProposal, updatePractice } from "@/api/sdk.gen";
import type { PracticeProposal } from "@/api/types.gen";
import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import { WorkspacePracticeProposals } from "@/areas/practices/admin/practices/WorkspacePracticeProposals";
import { practiceCatalogStructureScope } from "@/areas/practices/hooks/practice-catalog-cache";
import { refreshPracticeGuidance } from "@/areas/practices/hooks/practice-guidance-cache";
import {
	usePracticeRepositoryRefresh,
	useRecentSignIn,
} from "@/areas/practices/hooks/use-practice-repository";
import { panelState } from "@/components/common/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export default function PracticeProposals({ workspaceSlug }: { workspaceSlug: string }) {
	const queryClient = useQueryClient();
	const options = listPracticeProposalsOptions({ path: { workspaceSlug } });
	const proposals = useQuery({ ...options, staleTime: 0 });
	useQueryReadRefusal(options.queryKey, proposals.isError, proposals.error);
	const practices = useQuery(listPracticesOptions({ path: { workspaceSlug } }));
	const [selection, select] = useState<PracticeProposal>();
	const selected = proposals.data?.find(
		(row) =>
			row.versionId === selection?.versionId &&
			row.expectedVersionId === selection.expectedVersionId,
	);
	const versions = Object.fromEntries(
		(practices.data ?? []).map(({ currentVersion }) => [currentVersion.id, currentVersion]),
	);
	const trialId = selected?.ownTrialId;
	const [result] = useQueries({
		queries: (trialId === undefined ? [] : [trialId]).map((id) => ({
			...getPracticeTrialOptions({ path: { workspaceSlug, trialId: id } }),
			gcTime: 0,
			staleTime: 0,
		})),
	});
	const recent = useRecentSignIn();
	const { refreshPractice } = usePracticeRepositoryRefresh(workspaceSlug);
	const publish = useMutation({
		scope: practiceCatalogStructureScope(workspaceSlug),
		mutationFn: async (proposal: PracticeProposal) => {
			const path = { workspaceSlug, practiceSlug: proposal.slug };
			const { expectedVersionId, definition } = proposal;
			if (proposal.state === "DRAFT") {
				await activatePracticeDraft({
					path,
					body: { state: "ACTIVE", expectedVersionId },
					throwOnError: true,
				});
			} else {
				await updatePractice({ path, body: { definition, expectedVersionId }, throwOnError: true });
			}
		},
		onSuccess: async (_, proposal) => {
			select(undefined);
			await Promise.all([
				refreshPractice(proposal.slug),
				refreshPracticeGuidance(queryClient, workspaceSlug, proposal.slug),
				proposals.refetch(),
			]);
			toast.success(
				proposal.state === "DRAFT" ? "Practice put in use with feedback off" : "Practice updated",
			);
		},
		onError: async (problem, proposal) => {
			const challenge = stepUpChallengeOf(problem);
			if (challenge) {
				recent.ask(challenge);
				return;
			}
			toast.error("We could not save the practice", { description: problemDetailOf(problem) });
			await Promise.all([refreshPractice(proposal.slug), proposals.refetch()]);
		},
	});
	const dismiss = useMutation({
		mutationFn: async ({ versionId }: PracticeProposal) =>
			dismissPracticeProposal({ path: { workspaceSlug, versionId }, throwOnError: true }),
		onSuccess: async () => {
			select(undefined);
			await proposals.refetch();
			toast.success("Proposed change dismissed");
		},
		onError: async (problem) => {
			toast.error("We could not dismiss the proposed change", {
				description: problemDetailOf(problem),
			});
			await proposals.refetch();
		},
	});
	return (
		<>
			<WorkspacePracticeProposals
				state={panelState(proposals, (rows) => ({ status: "ready" as const, proposals: rows }))}
				selected={selected}
				versions={versions}
				result={result && panelState(result, (trial) => ({ status: "ready" as const, trial }))}
				pending={publish.isPending}
				onSelect={select}
				onPublish={publish.mutate}
				dismissing={dismiss.isPending}
				onDismiss={dismiss.mutate}
			/>
			<ConfirmAccessDialog {...recent.confirmation} />
		</>
	);
}
