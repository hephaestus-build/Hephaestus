import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	getPracticeTrialOptions,
	listPracticeProposalsOptions,
	listPracticesOptions,
} from "@/api/@tanstack/react-query.gen";
import {
	activatePracticeDraft,
	deletePracticeDraft,
	dismissPracticeProposal,
	updatePractice,
} from "@/api/sdk.gen";
import type { PracticeProposal } from "@/api/types.gen";
import { PracticeDeletionChangedDialog } from "@/areas/practices/admin/practices/PracticeDeletionChangedDialog";
import { WorkspacePracticeProposals } from "@/areas/practices/admin/practices/WorkspacePracticeProposals";
import { practiceCatalogStructureScope } from "@/areas/practices/hooks/practice-catalog-cache";
import { panelState } from "@/components/common/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import {
	cancelWorkspaceReads,
	invalidateWorkspaceReads,
} from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** Publishing, dismissing and deleting can change the tags of practices and groups. */
const PRACTICE_READS = new Set([
	"listPractices",
	"listPracticeGroups",
	"getPractice",
	"getPracticeGuidance",
	"listPracticeVersions",
	"listPracticeProposals",
	"listAdoptablePractices",
	"listPracticeReleases",
	"getPracticeRelease",
	"getFeedbackModeRollup",
]);

export default function PracticeProposals({
	workspaceSlug,
	deletedFocusId,
}: {
	workspaceSlug: string;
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
	const trialId = selected?.trialState === "ANSWERED" ? selected.ownTrialId : undefined;
	const [result] = useQueries({
		queries: (trialId === undefined ? [] : [trialId]).map((id) => ({
			...getPracticeTrialOptions({ path: { workspaceSlug, trialId: id } }),
			gcTime: 0,
			staleTime: 0,
		})),
	});
	const queryClient = useQueryClient();
	const refreshPractices = async () => {
		// A read started before the write must not refill its cache afterward.
		await cancelWorkspaceReads(queryClient, workspaceSlug, PRACTICE_READS);
		await invalidateWorkspaceReads(queryClient, workspaceSlug, PRACTICE_READS);
	};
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
			await refreshPractices();
			toast.success(
				proposal.state === "DRAFT" ? "Practice put in use with feedback off" : "Practice updated",
			);
		},
		onError: async (problem) => {
			toast.error("We could not save the practice", { description: problemDetailOf(problem) });
			await refreshPractices();
		},
	});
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
				state={panelState(proposals, (rows) => ({ status: "ready" as const, proposals: rows }))}
				selected={selected}
				versions={versions}
				result={result && panelState(result, (trial) => ({ status: "ready" as const, trial }))}
				pending={publish.isPending}
				onSelect={select}
				onPublish={publish.mutate}
				dismissing={dismiss.isPending}
				onDismiss={dismiss.mutate}
				deleting={remove.isPending}
				onDelete={remove.mutate}
				deletedFocusId={deletedFocusId}
			/>
		</>
	);
}
