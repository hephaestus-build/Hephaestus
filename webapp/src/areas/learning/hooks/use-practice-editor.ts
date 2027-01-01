import { useMutation, useQueryClient } from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import {
	createPracticeMutation,
	getPracticeQueryKey,
	getPracticeWorkflowQueryKey,
	listPracticeProposalsQueryKey,
	listPracticesQueryKey,
	updatePracticeMutation,
} from "@/api/@tanstack/react-query.gen";
import type { CreatePracticeRequest, Practice, UpdatePracticeRequest } from "@/api/types.gen";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";

import { practiceCatalogStructureScope, upsertPractice } from "./practice-catalog-cache";
import { refreshPracticeGuidance } from "./practice-guidance-cache";
import { refreshPracticeCatalog } from "./refresh-practice-catalog";

export interface PracticeEditor {
	create: (request: CreatePracticeRequest) => Promise<Practice>;
	/**
	 * Saves the definition and the selected group together against the version being edited.
	 */
	update: (
		practice: Practice,
		request: UpdatePracticeRequest,
		groupSlug?: string | null,
	) => Promise<Practice>;
	isPending: boolean;
}

/**
 * Saving a practice, wherever the form is hosted.
 *
 * Both calls reject rather than swallowing a failure: the form holds its guard down from submit
 * until it hears one way or the other, so resolving on failure would drop the draft.
 */
export function usePracticeEditor(workspaceSlug: string): PracticeEditor {
	const queryClient = useQueryClient();
	const listQueryKey = listPracticesQueryKey({ path: { workspaceSlug } });
	const scope = practiceCatalogStructureScope(workspaceSlug);

	const update = useMutation({
		...updatePracticeMutation(),
		scope,
		onError: (error) => {
			if (problemStatusOf(error) !== 409) {
				toast.error("We could not save the practice", { description: problemDetailOf(error) });
			}
		},
	});
	const create = useMutation({
		...createPracticeMutation(),
		scope,
		onError: (error) =>
			problemStatusOf(error) === 409
				? toast.error("A practice with this identifier already exists in this workspace")
				: toast.error("We could not create the practice", { description: problemDetailOf(error) }),
	});

	const store = async (practice: Practice) => {
		const detailQueryKey = getPracticeQueryKey({
			path: { workspaceSlug, practiceSlug: practice.slug },
		});
		queryClient.setQueryData(detailQueryKey, practice);
		queryClient.setQueryData<Practice[]>(listQueryKey, (practices) =>
			practices ? upsertPractice(practices, practice) : practices,
		);
		void queryClient.invalidateQueries({ queryKey: detailQueryKey });
		await Promise.all([
			refreshPracticeCatalog(queryClient, workspaceSlug),
			queryClient.invalidateQueries({
				queryKey: getPracticeWorkflowQueryKey({
					path: { workspaceSlug, practiceSlug: practice.slug },
				}),
			}),
			queryClient.invalidateQueries({
				queryKey: listPracticeProposalsQueryKey({ path: { workspaceSlug } }),
			}),
			refreshPracticeGuidance(queryClient, workspaceSlug, practice.slug),
		]);
	};

	return {
		isPending: update.isPending || create.isPending,
		update: async (practice, request, groupSlug) => {
			const path = { workspaceSlug, practiceSlug: practice.slug };
			await Promise.all([
				queryClient.cancelQueries({ queryKey: getPracticeQueryKey({ path }) }),
				queryClient.cancelQueries({ queryKey: listQueryKey }),
			]);
			const saved = await update.mutateAsync({
				path,
				body: groupSlug === undefined ? request : { ...request, placement: { groupSlug } },
			});
			await store(saved);
			toast.success("Practice saved");
			return saved;
		},
		create: async (request) => {
			await queryClient.cancelQueries({ queryKey: listQueryKey });
			const created = await create.mutateAsync({ path: { workspaceSlug }, body: request });
			await store(created);
			toast.success("Practice created");
			return created;
		},
	};
}
