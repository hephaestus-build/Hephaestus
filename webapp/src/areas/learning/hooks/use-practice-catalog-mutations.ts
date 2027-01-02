import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { toast } from "@/lib/toast";

import {
	createPracticeGroupMutation,
	deletePracticeGroupMutation,
	deletePracticeMutation,
	getPracticeGuidanceQueryKey,
	getPracticeQueryKey,
	listPracticeGroupsQueryKey,
	listPracticesOptions,
	listPracticesQueryKey,
	movePracticeMutation,
	reorderPracticeGroupsMutation,
	setPracticeStateMutation,
	updatePracticeGroupMutation,
} from "@/api/@tanstack/react-query.gen";
import type { Practice, PracticeGroup } from "@/api/types.gen";
import {
	applyPositions,
	applyPracticePositions,
	movePractice,
	practiceCatalogStructureScope,
	practicePositionSnapshot,
	removeGroup,
	unassignPractices,
	upsertGroup,
	upsertPractice,
} from "@/areas/learning/hooks/practice-catalog-cache";
import { refreshPracticeCatalog } from "@/areas/learning/hooks/refresh-practice-catalog";
import { byPosition } from "@/domain/learning/catalog-order";
import {
	filedUnder,
	pathString,
	usePendingMutationIds,
} from "@/lib/hooks/use-pending-mutation-ids";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";

const UNASSIGNED = "__unassigned__";

export function usePracticeCatalogMutations(workspaceSlug: string) {
	const queryClient = useQueryClient();
	const groupsQueryKey = listPracticeGroupsQueryKey({ path: { workspaceSlug } });
	const practicesQueryKey = listPracticesQueryKey({ path: { workspaceSlug } });
	const catalogKey = ["practice-catalog", workspaceSlug] as const;
	const groupMutationKey = [...catalogKey, "groups"] as const;
	const practiceMutationKey = [...catalogKey, "practices"] as const;
	const structuralScope = practiceCatalogStructureScope(workspaceSlug);
	const practiceQueryKey = (practiceSlug: string) =>
		getPracticeQueryKey({ path: { workspaceSlug, practiceSlug } });
	const applyPositionCaches = (positions: Pick<Practice, "groupSlug" | "position" | "slug">[]) => {
		queryClient.setQueryData<Practice[]>(practicesQueryKey, (practices = []) =>
			applyPracticePositions(practices, positions),
		);
		for (const { slug, groupSlug, position } of positions) {
			queryClient.setQueryData<Practice>(practiceQueryKey(slug), (practice) =>
				practice ? { ...practice, groupSlug, position } : practice,
			);
		}
	};
	const storePractice = (practice: Practice) => {
		queryClient.setQueryData(practiceQueryKey(practice.slug), practice);
		queryClient.setQueryData<Practice[]>(practicesQueryKey, (practices) =>
			practices ? upsertPractice(practices, practice) : practices,
		);
	};

	const refreshAfterLastWrite = async () => {
		if (queryClient.isMutating({ mutationKey: catalogKey }) === 1) {
			await refreshPracticeCatalog(queryClient, workspaceSlug);
		}
	};

	const createGroup = useMutation({
		...filedUnder(groupMutationKey, createPracticeGroupMutation()),
		scope: structuralScope,
		onMutate: async () => {
			await queryClient.cancelQueries({ queryKey: groupsQueryKey });
		},
		onSuccess: (created) => {
			queryClient.setQueryData<PracticeGroup[]>(groupsQueryKey, (groups) =>
				groups ? upsertGroup(groups, created) : groups,
			);
			toast.success("Group created");
		},
		onError: (error) => {
			toast.error(
				problemStatusOf(error) === 409
					? "A group with that name already exists"
					: "We could not create the group. Try again.",
			);
		},
		onSettled: refreshAfterLastWrite,
	});

	const updateGroup = useMutation({
		...filedUnder(groupMutationKey, updatePracticeGroupMutation()),
		scope: structuralScope,
		onMutate: async () => {
			await queryClient.cancelQueries({ queryKey: groupsQueryKey });
		},
		onError: () => {
			toast.error("We could not update the group. Try again.");
		},
		onSuccess: (updated) => {
			queryClient.setQueryData<PracticeGroup[]>(groupsQueryKey, (groups = []) =>
				upsertGroup(groups, updated),
			);
		},
		onSettled: refreshAfterLastWrite,
	});

	const deleteGroup = useMutation({
		...filedUnder(groupMutationKey, deletePracticeGroupMutation()),
		scope: structuralScope,
		onMutate: async () => {
			await Promise.all([
				queryClient.cancelQueries({ queryKey: groupsQueryKey }),
				queryClient.cancelQueries({ queryKey: practicesQueryKey }),
			]);
		},
		onSuccess: async (_data, variables) => {
			const slug = variables.path.groupSlug;
			queryClient.setQueryData<PracticeGroup[]>(groupsQueryKey, (groups = []) =>
				removeGroup(groups, slug),
			);
			const practices = queryClient.getQueryData<Practice[]>(practicesQueryKey) ?? [];
			const affected = practices.filter((practice) => practice.groupSlug === slug);
			applyPositionCaches(
				unassignPractices(practices, slug).map(({ groupSlug, position, slug: practiceSlug }) => ({
					groupSlug,
					position,
					slug: practiceSlug,
				})),
			);
			await Promise.all(
				affected.map(async (practice) => {
					const filters = { queryKey: practiceQueryKey(practice.slug), exact: true };
					// Cancel the in-flight read before refetching the reset basis; cache reuse can otherwise return the old basis.
					await queryClient.cancelQueries(filters);
					await queryClient.invalidateQueries(filters);
				}),
			);
			toast.success("Group deleted");
		},
		onError: (error) => {
			if (problemStatusOf(error) !== 412) {
				toast.error("We could not delete the group. Try again.");
			}
		},
		onSettled: refreshAfterLastWrite,
	});

	const reorderGroups = useMutation({
		...filedUnder(groupMutationKey, reorderPracticeGroupsMutation()),
		scope: structuralScope,
		onMutate: async (variables) => {
			await queryClient.cancelQueries({ queryKey: groupsQueryKey });
			const previousOrder = [...(queryClient.getQueryData<PracticeGroup[]>(groupsQueryKey) ?? [])]
				.sort(byPosition)
				.map((group) => group.slug);
			queryClient.setQueryData<PracticeGroup[]>(groupsQueryKey, (groups = []) =>
				applyPositions(groups, variables.body.slugs),
			);
			return { previousOrder };
		},
		onError: (_error, _variables, context) => {
			const previousOrder = context?.previousOrder;
			if (previousOrder) {
				queryClient.setQueryData<PracticeGroup[]>(groupsQueryKey, (groups = []) =>
					applyPositions(groups, previousOrder),
				);
			}
			toast.error("We could not reorder the groups. Try again.");
		},
		onSuccess: (updated) => {
			const order = [...updated].sort(byPosition).map((group) => group.slug);
			queryClient.setQueryData<PracticeGroup[]>(groupsQueryKey, (groups = []) =>
				applyPositions(groups, order),
			);
		},
		onSettled: refreshAfterLastWrite,
	});

	const place = useMutation({
		...filedUnder(practiceMutationKey, movePracticeMutation()),
		scope: structuralScope,
		onMutate: async (variables) => {
			await queryClient.cancelQueries({ queryKey: practicesQueryKey });
			const practices = queryClient.getQueryData<Practice[]>(practicesQueryKey) ?? [];
			const destinationGroupSlug = variables.body.groupSlug;
			const previous = practicePositionSnapshot(
				practices,
				variables.path.practiceSlug,
				destinationGroupSlug,
			);
			const optimistic = movePractice(
				practices,
				variables.path.practiceSlug,
				destinationGroupSlug,
				variables.body.position,
			);
			queryClient.setQueryData(practicesQueryKey, optimistic);
			const affectedSlugs = new Set(previous.map(({ slug }) => slug));
			applyPositionCaches(
				optimistic
					.filter(({ slug }) => affectedSlugs.has(slug))
					.map(({ slug, groupSlug, position }) => ({ slug, groupSlug, position })),
			);
			return { previous };
		},
		onError: (_error, _variables, context) => {
			const previous = context?.previous;
			if (previous) {
				applyPositionCaches(previous);
			}
			toast.error("We could not move the practice. Try again.");
		},
		onSuccess: (updated) => {
			applyPositionCaches(
				updated.map(({ slug, groupSlug, position }) => ({ slug, groupSlug, position })),
			);
		},
		onSettled: refreshAfterLastWrite,
	});

	const deletePractice = useMutation({
		...filedUnder(practiceMutationKey, deletePracticeMutation()),
		scope: structuralScope,
		onMutate: async (variables) => {
			await Promise.all([
				queryClient.cancelQueries({ queryKey: practicesQueryKey }),
				queryClient.cancelQueries({
					queryKey: practiceQueryKey(variables.path.practiceSlug),
					exact: true,
				}),
			]);
		},
		onSuccess: (_data, variables) => {
			const { practiceSlug } = variables.path;
			queryClient.removeQueries({
				queryKey: getPracticeGuidanceQueryKey({ path: { workspaceSlug, practiceSlug } }),
				exact: true,
			});
			queryClient.setQueryData<Practice[]>(practicesQueryKey, (practices = []) =>
				practices.filter((practice) => practice.slug !== practiceSlug),
			);
			queryClient.removeQueries({ queryKey: practiceQueryKey(practiceSlug), exact: true });
			toast.success("Practice deleted");
		},
		onError: (error) => {
			if (problemStatusOf(error) === 412) {
				return;
			}
			if (problemStatusOf(error) === 409) {
				toast.error("We could not delete the practice", {
					description: problemDetailOf(error),
				});
				return;
			}
			toast.error("We could not delete the practice. Try again.");
		},
		onSettled: refreshAfterLastWrite,
	});

	/** Stop keeps its refusal in the dialog that asked for it. Resume has no dialog, so it uses a toast. */
	const setPracticeState = useMutation({
		...filedUnder(practiceMutationKey, setPracticeStateMutation()),
		scope: structuralScope,
		onMutate: async (variables) => {
			await Promise.all([
				queryClient.cancelQueries({ queryKey: practicesQueryKey }),
				queryClient.cancelQueries({
					queryKey: practiceQueryKey(variables.path.practiceSlug),
					exact: true,
				}),
			]);
		},
		onSuccess: (updated) => {
			storePractice(updated);
			toast.success(updated.state === "STOPPED" ? "Practice stopped" : "Practice resumed");
		},
		onError: (error, variables) => {
			if (variables.body.state === "ACTIVE") {
				toast.error("We could not resume the practice", { description: problemDetailOf(error) });
			}
		},
		onSettled: refreshAfterLastWrite,
	});

	const { data: practices = [] } = useQuery({
		...listPracticesOptions({ path: { workspaceSlug } }),
		select: (all) => all.map(({ slug, groupSlug }) => ({ slug, groupSlug })),
	});
	const pendingGroupSlugs = usePendingMutationIds(groupMutationKey, (variables) =>
		pathString(variables, "groupSlug"),
	);
	const pendingPracticeSlugs = usePendingMutationIds(practiceMutationKey, (variables) =>
		pathString(variables, "practiceSlug"),
	);
	const blockedPracticeOrderBuckets = new Set<string>();
	const blockedMoveDestinationSlugs = new Set<string>();
	if (place.isPending) {
		blockedPracticeOrderBuckets.add(UNASSIGNED);
		blockedMoveDestinationSlugs.add(UNASSIGNED);
		for (const practice of practices) {
			if (hasText(practice.groupSlug)) {
				blockedPracticeOrderBuckets.add(practice.groupSlug);
				blockedMoveDestinationSlugs.add(practice.groupSlug);
			}
		}
	}
	if (deleteGroup.isPending) {
		const deletingGroupSlug = deleteGroup.variables.path.groupSlug;
		blockedPracticeOrderBuckets.add(deletingGroupSlug);
		blockedPracticeOrderBuckets.add(UNASSIGNED);
		blockedMoveDestinationSlugs.add(deletingGroupSlug);
		blockedMoveDestinationSlugs.add(UNASSIGNED);
	}
	if (deletePractice.isPending) {
		const practice = practices.find(
			({ slug }) => slug === deletePractice.variables.path.practiceSlug,
		);
		const bucket = practice?.groupSlug ?? UNASSIGNED;
		blockedPracticeOrderBuckets.add(bucket);
		blockedMoveDestinationSlugs.add(bucket);
	}
	return {
		groupStructurePending:
			createGroup.isPending || deleteGroup.isPending || reorderGroups.isPending || place.isPending,
		createGroup,
		deleteGroup,
		deletePractice,
		movePractice: place,
		pendingGroupSlugs,
		pendingPracticeSlugs,
		blockedMoveDestinationSlugs,
		blockedPracticeOrderBuckets,
		reorderGroups,
		setPracticeState,
		updateGroup,
	};
}
