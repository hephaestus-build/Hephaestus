import { useQuery, useMutation } from "@tanstack/react-query";
import { useState } from "react";
import { toast } from "@/lib/toast";

import { previewGroupAdoptionOptions } from "@/api/@tanstack/react-query.gen";
import { getPractice, previewPracticeRelease } from "@/api/sdk.gen";
import type { Practice, PracticeGroup } from "@/api/types.gen";
import { parseGroupAdoptionPreview } from "@/areas/practices/admin/practices/catalog-adoption";
import { workflowLabel } from "@/areas/practices/admin/practices/workflow-label";
import type { Answer } from "@/areas/practices/admin/practices/WorkspaceExpectation";
import type { ResetToCatalogState } from "@/areas/practices/admin/practices/WorkspaceResetToCatalogDialog";
import { combineReadFailures } from "@/lib/panel-state";
import { currentDefinition } from "@/lib/practice-definition";
import { problemDetailOf, problemIsRetryable, problemStatusOf } from "@/lib/problem-detail";

import {
	practiceGroupResponseOptions,
	type usePracticeCatalogMutations,
} from "./use-practice-catalog-mutations";

interface ResetTarget {
	kind: "practice" | "group";
	slug: string;
}

export function usePracticeCatalogReset({
	workspaceSlug,
	groups,
	practices,
	mutations,
	onReset,
}: {
	workspaceSlug: string;
	groups: PracticeGroup[] | undefined;
	practices: Practice[] | undefined;
	onReset: () => Promise<void>;
	mutations: Pick<ReturnType<typeof usePracticeCatalogMutations>, "resetGroup" | "resetPractice">;
}) {
	const [resetTarget, setResetTarget] = useState<ResetTarget | null>(null);
	const [resetStale, setResetStale] = useState(false);
	const resetGroupQuery = useQuery({
		...practiceGroupResponseOptions({ workspaceSlug, groupSlug: resetTarget?.slug ?? "" }),
		enabled: resetTarget?.kind === "group",
	});
	const resetGroup = resetTarget?.kind === "group" ? resetGroupQuery.data?.group : undefined;
	const preview = useMutation({
		gcTime: 0,
		mutationFn: async (slug: string) => {
			const { data: practice } = await getPractice({
				path: { workspaceSlug, practiceSlug: slug },
				throwOnError: true,
			});
			const expectedVersionId = practice.currentVersion.id;
			const { data: proposal } = await previewPracticeRelease({
				path: { workspaceSlug, slug },
				body: {
					choices: {},
					workflowChoice: "OFFERED",
					reset: true,
					targets: [{ practiceSlug: slug, expectedVersionId }],
				},
				throwOnError: true,
			});
			return { proposal, expectedVersionId };
		},
	});
	const resetGroupOfferQuery = useQuery({
		...previewGroupAdoptionOptions({
			path: { workspaceSlug, slug: resetGroup?.catalogOrigin.catalogSlug ?? "" },
		}),
		select: parseGroupAdoptionPreview,
		enabled: resetGroup?.catalogOrigin.catalogSlug != null,
	});
	let resetState: ResetToCatalogState = { status: "loading" };

	const failure = combineReadFailures(
		resetTarget?.kind === "group" ? [resetGroupQuery, resetGroupOfferQuery] : [],
		(problem) => !problemIsRetryable(problem),
	);
	if (failure !== undefined) {
		resetState = failure;
	} else if (resetTarget?.kind === "practice") {
		if (preview.isError) {
			resetState = {
				status: "error",
				error: preview.error,
				pending: false,
				onRetry: () => preview.mutate(resetTarget.slug),
			};
		} else if (preview.isSuccess) {
			const { proposal } = preview.data;
			const { current, offered, needsExpectation, currentWorkflow, offeredWorkflow, etag } =
				proposal;
			resetState = {
				status: "ready",
				comparison: {
					kind: "practice",
					current,
					offered,
					packageChanges: proposal.packageChanges,
					needsExpectation,
					tag: etag,
					workflow: {
						current: workflowLabel(currentWorkflow),
						offered: workflowLabel(offeredWorkflow),
					},
					blockedReason: proposal.targets.find((row) => row.practiceSlug === resetTarget.slug)
						?.blockedReason,
				},
			};
		}
	} else if (resetGroup && resetGroupOfferQuery.data) {
		const { name, description, icon, color } = resetGroup;
		resetState = {
			status: "ready",
			comparison: {
				kind: "group",
				current: { name, description, icon, color },
				offered: resetGroupOfferQuery.data.definition,
			},
		};
	}
	const resetPractice = practices?.find(({ slug }) => slug === resetTarget?.slug);
	let resetName = "";
	if (resetTarget?.kind === "group") {
		resetName =
			resetGroup?.name ?? groups?.find(({ slug }) => slug === resetTarget.slug)?.name ?? "";
	} else if (resetPractice !== undefined) {
		resetName = currentDefinition(resetPractice).name;
	}
	const closeReset = () => {
		preview.reset();
		setResetTarget(null);
		setResetStale(false);
	};
	const openReset = (target: ResetTarget) => {
		setResetStale(false);
		setResetTarget(target);
		if (target.kind === "practice") {
			preview.mutate(target.slug);
		}
	};
	const reloadComparison = async () => {
		if (resetTarget?.kind === "practice") {
			preview.mutate(resetTarget.slug);
		} else {
			await Promise.all([resetGroupOfferQuery.refetch(), resetGroupQuery.refetch()]);
		}
		setResetStale(true);
	};
	const resetRefused = (error: unknown) => {
		if (problemStatusOf(error) !== 412 && problemStatusOf(error) !== 409) {
			toast.error("We could not reset to the catalog. Nothing was changed.", {
				description: problemDetailOf(error),
			});
			return;
		}
		void reloadComparison();
	};
	const confirmReset = (answer?: Answer) => {
		if (resetTarget?.kind === "practice" && preview.data) {
			mutations.resetPractice.mutate(
				{
					path: { workspaceSlug, practiceSlug: resetTarget.slug },
					query: { expectedVersionId: preview.data.expectedVersionId },
					body: answer ?? {},
					headers: { "If-Match": `"${preview.data.proposal.etag}"` },
				},
				{
					onSuccess: async () => {
						closeReset();
						await onReset();
					},
					onError: resetRefused,
				},
			);
		} else if (resetGroup && resetGroupQuery.data) {
			mutations.resetGroup.mutate(
				{
					path: { workspaceSlug, groupSlug: resetGroup.slug },
					headers: { "If-Match": resetGroupQuery.data.etag },
				},
				{
					onSuccess: async () => {
						closeReset();
						await onReset();
					},
					onError: resetRefused,
				},
			);
		}
	};

	return {
		target: resetTarget,
		name: resetName,
		state: resetState,
		stale: resetStale,
		open: openReset,
		close: closeReset,
		confirm: confirmReset,
	};
}
