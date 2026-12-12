import { useMutation, useQueryClient } from "@tanstack/react-query";
import { useRef, useState } from "react";
import { toast } from "@/lib/toast";

import {
	getFeedbackModeRollupQueryKey,
	listPracticeGroupsQueryKey,
	listPracticesQueryKey,
	setGroupFeedbackModeMutation,
	setPracticeFeedbackModeMutation,
} from "@/api/@tanstack/react-query.gen";
import type { PracticeGroup } from "@/api/types.gen";
import { filedUnder, pathString, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import type { FeedbackMode } from "@/lib/practice-feedback-mode";
import { problemDetailOf } from "@/lib/problem-detail";

export interface BulkProgress {
	done: number;
	total: number;
}

// Feedback-mode inheritance is server-owned; invalidate its projections rather than predict the chain locally.
export function usePracticeFeedbackModeMutations(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const [bulk, setBulk] = useState<BulkProgress | null>(null);
	// Mutation callbacks capture render state; a ref exposes the practices a bulk write is changing now.
	const bulkPractices = useRef(new Set<string>());
	const groupMutationKey = ["practice-feedback-mode", workspaceSlug, "groups"] as const;
	const practiceMutationKey = ["practice-feedback-mode", workspaceSlug, "practices"] as const;

	const invalidateResolved = () => {
		void queryClient.invalidateQueries({
			queryKey: getFeedbackModeRollupQueryKey({ path: { workspaceSlug } }),
		});
		void queryClient.invalidateQueries({
			queryKey: listPracticesQueryKey({ path: { workspaceSlug } }),
		});
	};

	const setGroupFeedbackMode = useMutation({
		...filedUnder(groupMutationKey, setGroupFeedbackModeMutation()),
		onSuccess: (updated) => {
			queryClient.setQueryData<PracticeGroup[]>(
				listPracticeGroupsQueryKey({ path: { workspaceSlug } }),
				(groups) => groups?.map((group) => (group.slug === updated.slug ? updated : group)),
			);
		},
		onError: (error) =>
			toast.error("We could not change the group", { description: problemDetailOf(error) }),
		onSettled: () => {
			if (queryClient.isMutating({ mutationKey: groupMutationKey }) === 1) {
				void queryClient.invalidateQueries({
					queryKey: listPracticeGroupsQueryKey({ path: { workspaceSlug } }),
				});
				invalidateResolved();
			}
		},
	});

	const setPracticeFeedbackMode = useMutation({
		...filedUnder(practiceMutationKey, setPracticeFeedbackModeMutation()),
		// A bulk write reports once, in its summary: a failure stays until it is closed, so one message per
		// practice would leave a pile to close. A single change made meanwhile still reports itself.
		onError: (error, { path }) => {
			if (!bulkPractices.current.has(path.practiceSlug)) {
				toast.error("We could not change the practice", { description: problemDetailOf(error) });
			}
		},
		// Bulk writes share one final refetch instead of refetching after each member write.
		onSettled: (_data, _error, { path }) => {
			if (!bulkPractices.current.has(path.practiceSlug)) {
				invalidateResolved();
			}
		},
	});

	const setManyPracticeFeedbackModes = async (
		practiceSlugs: readonly string[],
		feedbackMode: FeedbackMode | null,
	) => {
		if (practiceSlugs.length === 0) {
			return;
		}
		let failed = 0;
		setBulk({ done: 0, total: practiceSlugs.length });
		for (const [index, practiceSlug] of practiceSlugs.entries()) {
			bulkPractices.current.add(practiceSlug);
			try {
				await setPracticeFeedbackMode.mutateAsync({
					path: { workspaceSlug, practiceSlug },
					// Handing the practice back to its inherited mode also clears its choice about posting on the work.
					body:
						feedbackMode === null
							? { feedbackMode, workCopyEnabled: true }
							: { feedbackMode, workCopyEnabled: null },
				});
			} catch {
				failed += 1;
			}
			bulkPractices.current.delete(practiceSlug);
			setBulk({ done: index + 1, total: practiceSlugs.length });
		}
		setBulk(null);
		invalidateResolved();

		const changed = practiceSlugs.length - failed;
		if (failed === 0) {
			toast.success(`Changed ${changed} ${changed === 1 ? "practice" : "practices"}`);
		} else if (changed === 0) {
			toast.error(
				`We could not change ${failed} ${failed === 1 ? "practice" : "practices"}. Try again.`,
			);
		} else {
			toast.warning(
				`Changed ${changed} of ${practiceSlugs.length}. ${failed} could not be changed.`,
			);
		}
	};

	const pendingGroupSlugs = usePendingMutationIds(groupMutationKey, (variables) =>
		pathString(variables, "groupSlug"),
	);
	const pendingPracticeSlugs = usePendingMutationIds(practiceMutationKey, (variables) =>
		pathString(variables, "practiceSlug"),
	);

	return {
		bulk,
		pendingGroupSlugs,
		pendingPracticeSlugs,
		setGroupFeedbackMode,
		setPracticeFeedbackMode,
		setManyPracticeFeedbackModes,
	};
}
