import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	getLlmUsageReportOptions,
	getMemberOnboardingOptions,
	getWorkspaceOptions,
	listModelAssignmentsOptions,
	listModelAssignmentsQueryKey,
	workspaceGetLlmSettingsOptions,
	workspaceListAvailableLlmModelsOptions,
} from "@/api/@tanstack/react-query.gen";
import { assignModel, removeModelAssignment } from "@/api/sdk.gen";
import type { ModelAssignmentRequest } from "@/api/types.gen";
import {
	type ModelAssignmentsPageProps,
	type BindingTarget,
	type BindingWrite,
	bindingTargetKey,
} from "@/areas/ai/models/admin/workspace-llm/ModelAssignmentsPage";
import { currentMonthUtc } from "@/areas/ai/usage/admin/usage-utils";
import {
	UNKNOWN_MODEL_PURPOSE_DEF,
	MODEL_PURPOSE_DEFS,
	isModelPurpose,
} from "@/areas/ai/vocabulary/model-purpose-defs";
import { definitionFor } from "@/components/patterns/status/status-def";
import {
	UNKNOWN_DATA_HANDLING_DEF,
	DATA_HANDLING_DEFS,
	DATA_HANDLING_TIERS,
	type DataHandlingTier,
} from "@/domain/learning/data-handling-defs";
import { usePendingMutationIds } from "@/lib/hooks/use-pending-mutation-ids";
import { isRecord } from "@/lib/is-record";
import { combineReadFailures, type LoadState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { isRefusal } from "./read-refusal";

const MODEL_ASSIGNMENT_WRITE_MUTATION_KEY = ["workspaceWriteModelAssignment"];

const isDataHandlingTier = (value: unknown): value is DataHandlingTier =>
	typeof value === "string" && DATA_HANDLING_TIERS.some((tier) => tier === value);

interface BindingClear {
	target: BindingTarget;
}

interface BindingSave extends BindingClear {
	body: ModelAssignmentRequest;
}

/** The mutation cache types `variables` as `unknown`; only a write that names a real row counts. */
function targetKeyOf(variables: unknown): string | undefined {
	if (!isRecord(variables) || !isRecord(variables.target)) {
		return undefined;
	}
	const { purpose, tier } = variables.target;
	return typeof purpose === "string" && isModelPurpose(purpose) && isDataHandlingTier(tier)
		? bindingTargetKey({ purpose, tier })
		: undefined;
}

/**
 * The slot refusal names the model's declared tier as a property of the problem body, so the row
 * can say it in the registry's words. A refusal without one is shown as the server phrased it.
 */
function slotRefusalOf(error: unknown): string {
	const declaredTier = isRecord(error) ? error.declaredTier : undefined;
	return isDataHandlingTier(declaredTier)
		? `This model is declared as ${definitionFor(DATA_HANDLING_DEFS, declaredTier, UNKNOWN_DATA_HANDLING_DEF).label}. Assign it under ${definitionFor(DATA_HANDLING_DEFS, declaredTier, UNKNOWN_DATA_HANDLING_DEF).label}.`
		: problemDetailOf(error);
}

export function useModelAssignments(workspaceSlug: string) {
	const queryClient = useQueryClient();

	const saveKey = [...MODEL_ASSIGNMENT_WRITE_MUTATION_KEY, workspaceSlug, "save"];
	const clearKey = [...MODEL_ASSIGNMENT_WRITE_MUTATION_KEY, workspaceSlug, "clear"];

	const bindingsOptions = listModelAssignmentsOptions({ path: { workspaceSlug } });
	const workspaceOptions = getWorkspaceOptions({ path: { workspaceSlug } });
	const llmSettingsOptions = workspaceGetLlmSettingsOptions({ path: { workspaceSlug } });
	const availableModelsOptions = workspaceListAvailableLlmModelsOptions({
		path: { workspaceSlug },
	});
	const bindingsQuery = useQuery(bindingsOptions);
	const workspaceQuery = useQuery(workspaceOptions);
	const llmSettingsQuery = useQuery(llmSettingsOptions);
	const availableModelsQuery = useQuery(availableModelsOptions);
	useQueryReadRefusal(bindingsOptions.queryKey, bindingsQuery.isError, bindingsQuery.error);
	useQueryReadRefusal(workspaceOptions.queryKey, workspaceQuery.isError, workspaceQuery.error);
	useQueryReadRefusal(
		llmSettingsOptions.queryKey,
		llmSettingsQuery.isError,
		llmSettingsQuery.error,
	);
	useQueryReadRefusal(
		availableModelsOptions.queryKey,
		availableModelsQuery.isError,
		availableModelsQuery.error,
	);
	const usageQuery = useQuery({
		...getLlmUsageReportOptions({ path: { workspaceSlug }, query: { month: currentMonthUtc() } }),
		staleTime: 60_000,
	});

	const pageQueries = [bindingsQuery, workspaceQuery, llmSettingsQuery, availableModelsQuery];
	const failure = combineReadFailures(pageQueries, isRefusal);
	const loaded = pageQueries.every((query) => query.data !== undefined);
	// A refusal hides the page even over cached data. Any other failure leaves loaded rows, and the
	// drafts in them, on screen beside the retry; a failure before anything loaded still blocks.
	const blockingFailure = failure !== undefined && (!loaded || isRefusal(failure.error));

	const invalidateBindings = async () =>
		Promise.all([
			queryClient.invalidateQueries({
				queryKey: listModelAssignmentsQueryKey({ path: { workspaceSlug } }),
			}),
			queryClient.invalidateQueries(getMemberOnboardingOptions({ path: { workspaceSlug } })),
		]);

	const [saveRevisions, setSaveRevisions] = useState<Partial<Record<string, number>>>({});
	const bumpSaveRevision = (target: BindingTarget) => {
		const key = bindingTargetKey(target);
		setSaveRevisions((current) => ({ ...current, [key]: (current[key] ?? 0) + 1 }));
	};

	const [saveErrors, setSaveErrors] = useState<Partial<Record<string, string>>>({});
	const setSaveError = (target: BindingTarget, error: string | undefined) =>
		setSaveErrors((current) => ({ ...current, [bindingTargetKey(target)]: error }));

	// A binding write changes sibling routes; wait for the whole set before reseeding forms.
	const saveBinding = useMutation({
		mutationKey: saveKey,
		mutationFn: async ({ target, body }: BindingSave) => {
			await assignModel({
				path: { workspaceSlug, purpose: target.purpose },
				query: { dataHandlingTier: target.tier },
				body,
				throwOnError: true,
			});
		},
		onSuccess: async (_data, { target }) => {
			await invalidateBindings();
			bumpSaveRevision(target);
			// One Save can send several tiers of a purpose. They report as one.
			toast.success(
				`Assignment saved for ${definitionFor(MODEL_PURPOSE_DEFS, target.purpose, UNKNOWN_MODEL_PURPOSE_DEF).title}`,
				{ id: `assignment-saved:${target.purpose}` },
			);
		},
		onError: (error, { target }) => {
			// A refusal of the row's own choice stays on the row: the slot's tier (409), or a model
			// that cannot serve the purpose (400). Anything else is not about the choice.
			const status = problemStatusOf(error);
			if (status === 409) {
				setSaveError(target, slotRefusalOf(error));
				return;
			}
			if (status === 400) {
				setSaveError(target, problemDetailOf(error));
				return;
			}
			toast.error(
				`We could not save the assignment for ${definitionFor(MODEL_PURPOSE_DEFS, target.purpose, UNKNOWN_MODEL_PURPOSE_DEF).title}`,
				{
					description: problemDetailOf(error),
				},
			);
		},
	});

	const clearBinding = useMutation({
		mutationKey: clearKey,
		mutationFn: async ({ target }: BindingClear) => {
			await removeModelAssignment({
				path: { workspaceSlug, purpose: target.purpose },
				query: { dataHandlingTier: target.tier },
				throwOnError: true,
			});
		},
		onSuccess: async (_data, { target }) => {
			await invalidateBindings();
			bumpSaveRevision(target);
			toast.success(
				`Assignment cleared for ${definitionFor(MODEL_PURPOSE_DEFS, target.purpose, UNKNOWN_MODEL_PURPOSE_DEF).title}`,
			);
		},
		onError: (error, { target }) => {
			toast.error(
				`We could not clear the assignment for ${definitionFor(MODEL_PURPOSE_DEFS, target.purpose, UNKNOWN_MODEL_PURPOSE_DEF).title}`,
				{
					description: problemDetailOf(error),
				},
			);
		},
	});

	const savingTargets = usePendingMutationIds(saveKey, targetKeyOf);
	const clearingTargets = usePendingMutationIds(clearKey, targetKeyOf);
	const pendingWrites = new Map<string, BindingWrite>([
		...[...clearingTargets].map((key) => [key, "CLEAR"] as const),
		...[...savingTargets].map((key) => [key, "SAVE"] as const),
	]);

	let pageState: LoadState = { status: "loading" };
	if (blockingFailure) {
		pageState = failure;
	} else if (loaded) {
		pageState = { status: "ready" };
	}
	const refreshFailure = blockingFailure ? undefined : failure;
	return {
		page: {
			workspaceSlug,
			state: pageState,
			refreshFailure,
			bindings: bindingsQuery.data ?? [],
			availableModels: availableModelsQuery.data ?? [],
			practicesEnabled: workspaceQuery.data?.practicesEnabled ?? false,
			ownProviderAllowed: llmSettingsQuery.data?.ownProviderAllowed ?? false,
			usage: usageQuery.data,
			pendingWrites,
			saveRevisions,
			saveErrors,
			onSave: (target, body) => {
				setSaveError(target, undefined);
				saveBinding.mutate({ target, body });
			},
			onTurnOff: (target) => {
				setSaveError(target, undefined);
				clearBinding.mutate({ target });
			},
		} satisfies ModelAssignmentsPageProps,
		providerProps: {
			workspaceSlug,
			ownProviderAllowed: llmSettingsQuery.data?.ownProviderAllowed ?? false,
			onWrite: invalidateBindings,
		},
	};
}
