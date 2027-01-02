import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";

import {
	getPracticeTrialOptions,
	listPracticeProposalsOptions,
	listPracticesOptions,
} from "@/api/@tanstack/react-query.gen";
import { deletePracticeDraft, dismissPracticeProposal } from "@/api/sdk.gen";
import type { PracticeDefinitionOptions, PracticeProposal } from "@/api/types.gen";
import { PracticeDeletionChangedDialog } from "@/areas/learning/catalog/adoption/admin/PracticeDeletionChangedDialog";
import { WorkspacePracticeProposals } from "@/areas/learning/catalog/adoption/admin/WorkspacePracticeProposals";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useEvidenceRead } from "@/runtime/tanstack-query/use-evidence-read";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { usePracticeWorkflow } from "./-PracticeWorkflowPanel";
import { useRefreshPractices } from "./-refresh-practices";

export default function PracticeProposals({
	definitionOptions,
	workspaceSlug,
	deletedFocusId,
}: {
	workspaceSlug: string;
	definitionOptions?: PracticeDefinitionOptions;
	deletedFocusId: string;
}) {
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
	const trialId = selected?.trialState === "ANSWERED" ? selected.trialId : undefined;
	const trial = useEvidenceRead({
		...getPracticeTrialOptions({ path: { workspaceSlug, trialId: trialId ?? "" } }),
		enabled: trialId !== undefined,
	});
	const expired = trial.status === "error" && problemStatusOf(trial.error) === 404;
	const result = trial.status === "ready" ? { status: trial.status, trial: trial.data } : trial;
	const refreshPractices = useRefreshPractices(workspaceSlug);
	const workflow = usePracticeWorkflow(
		workspaceSlug,
		selected?.slug ?? "",
		selected !== undefined,
		selected?.versionId,
	);
	const dismiss = useMutation({
		mutationFn: async ({ versionId }: PracticeProposal) =>
			dismissPracticeProposal({ path: { workspaceSlug, versionId }, throwOnError: true }),
		onSuccess: async () => {
			select(undefined);
			await refreshPractices();
			toast.success("Proposed change dismissed");
		},
		onError: async (problem) => {
			toast.error("We could not dismiss the proposed change", {
				description: problemDetailOf(problem),
			});
			await refreshPractices();
		},
	});
	const remove = useMutation({
		mutationFn: async ({ slug, etag }: PracticeProposal) =>
			deletePracticeDraft({
				path: { workspaceSlug, practiceSlug: slug },
				headers: { "If-Match": etag },
				throwOnError: true,
			}),
		onSuccess: async () => {
			select(undefined);
			await refreshPractices();
			toast.success("Draft deleted");
		},
		onError: async (problem) => {
			if (problemStatusOf(problem) === 412) {
				select(undefined);
			} else {
				toast.error("We could not delete the draft", { description: problemDetailOf(problem) });
			}
			await refreshPractices();
		},
	});
	return (
		<>
			{problemStatusOf(remove.error) === 412 && (
				<PracticeDeletionChangedDialog subject="draft" onClose={remove.reset} />
			)}
			<WorkspacePracticeProposals
				definitionOptions={definitionOptions}
				state={panelState(proposals, (rows) => ({ status: "ready" as const, proposals: rows }))}
				selected={selected}
				versions={versions}
				result={trialId === undefined || expired ? undefined : result}
				workflow={workflow}
				onSelect={select}

				dismissing={dismiss.isPending}
				onDismiss={dismiss.mutate}
				deleting={remove.isPending}
				onDelete={remove.mutate}
				deletedFocusId={deletedFocusId}
			/>
		</>
	);
}
