import { useMutation, useQuery, useQueryClient, type UseQueryResult } from "@tanstack/react-query";
import { useState } from "react";
import {
	adminCompleteLlmModelPriceMutation,
	adminCreateLlmModelMutation,
	adminDeleteLlmModelMutation,
	adminListIncompleteLlmModelPricesOptions,
	adminListIncompleteLlmModelPricesQueryKey,
	adminListLlmModelsOptions,
	adminListLlmModelsQueryKey,
	adminProbeLlmModelCapabilitiesMutation,
	adminUpdateLlmModelMutation,
	adminUpdateLlmModelPriceMutation,
	adminUpdateLlmModelSharingMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	AdminListWorkspacesResponse,
	CreateLlmConnectionRequest,
	LlmConnection,
	LlmModel,
	UpdateLlmConnectionRequest,
	UpdateLlmModelSharingRequest,
} from "@/api/types.gen";
import type { AdminLlmConnectionFormDialogProps } from "@/areas/ai/models/admin/instance-llm/AdminLlmConnectionFormDialog";
import type { AdminLlmConnectionsTableProps } from "@/areas/ai/models/admin/instance-llm/AdminLlmConnectionsTable";
import type { AdminLlmModelAccessDialogProps } from "@/areas/ai/models/admin/instance-llm/AdminLlmModelAccessDialog";
import type { AdminLlmModelCacheRatesDialogProps } from "@/areas/ai/models/admin/instance-llm/AdminLlmModelCacheRatesDialog";
import type { AdminLlmModelFormDialogProps } from "@/areas/ai/models/admin/instance-llm/AdminLlmModelFormDialog";
import type { AdminLlmModelsSectionProps } from "@/areas/ai/models/admin/instance-llm/AdminLlmModelsSection";

import {
	type AdminLlmModelSaveBody,
	AdminLlmModelSaveError,
	saveAdminLlmModelSafely,
} from "@/areas/ai/models/forms/admin-llm-model-save";
import {
	toolChoiceTestState,
	warnUntestedToolChoice,
} from "@/areas/ai/models/forms/llm-tool-choice-test";

import type { ConfirmAccessDialogProps } from "@/components/patterns/access/ConfirmAccessDialog";
import { signInChoice } from "@/domain/integrations/login";
import {
	filedUnder,
	pathNumber,
	usePendingMutationIds,
} from "@/lib/hooks/use-pending-mutation-ids";
import { panelState, readRetry } from "@/lib/panel-state";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useRecentSignIn } from "@/runtime/auth/use-recent-sign-in";

import { useInstanceConnections } from "./use-instance-connections";
import { useInstanceSettings } from "./use-instance-settings";

const MODEL_WRITE_MUTATION_KEY = ["adminWriteLlmModel"];
const PRICE_WRITE_MUTATION_KEY = ["adminWriteLlmModelPrice"];

/**
 * The one dialog the page shows; they are modal, so at most one is open. Every opening and every
 * close is a new object, the closed page included, so a write that finishes after its dialog was
 * dismissed, or after another one came and went, finds a different object and leaves what is open now
 * alone. A request for a fresh sign-in takes the place of the dialog it came from rather than stacking
 * a second focus trap on it.
 */
type RouteDialog =
	| { kind: "idle" }
	| { kind: "addConnection" }
	| { kind: "editConnection"; connection: LlmConnection }
	| { kind: "addModel"; connectionId: number }
	| { kind: "editModel"; model: LlmModel }
	| { kind: "access"; model: LlmModel }
	| { kind: "cacheRates"; model: LlmModel }
	| { kind: "challenge"; challenge: StepUpChallenge };
type ConnectionDialog = Extract<RouteDialog, { kind: "addConnection" | "editConnection" }>;
type ModelDialog = Extract<RouteDialog, { kind: "addModel" | "editModel" }>;
type AccessDialog = Extract<RouteDialog, { kind: "access" }>;
type CacheRatesDialogState = Extract<RouteDialog, { kind: "cacheRates" }>;

/** Closes the dialog only if it is still the one the result belongs to. */
function closedIf(origin: RouteDialog | null) {
	return function closeOrigin(current: RouteDialog): RouteDialog {
		return current === origin ? { kind: "idle" } : current;
	};
}

/** Asks for a fresh sign-in only if what sent the refused request is still what is open. */
function challengedIf(origin: RouteDialog, challenge: StepUpChallenge) {
	return function askOrigin(current: RouteDialog): RouteDialog {
		return current === origin ? { kind: "challenge", challenge } : current;
	};
}

/**
 * One model save, from first request to last. A new model has no id yet, so its save is filed under
 * the connection it is added to.
 */
interface ModelSave {
	path: { id: number } | { connectionId: number };
	connectionId: number;
	editing: LlmModel | null;
	body: AdminLlmModelSaveBody;
}

const creatingOnConnection = (variables: unknown) =>
	pathNumber(variables, "id") === undefined ? pathNumber(variables, "connectionId") : undefined;

export function useInstanceModels(
	workspacesQuery: UseQueryResult<AdminListWorkspacesResponse, unknown>,
) {
	const queryClient = useQueryClient();

	const [dialog, setDialog] = useState<RouteDialog>(() => ({ kind: "idle" }));
	const connectionDialog: ConnectionDialog | null =
		dialog.kind === "addConnection" || dialog.kind === "editConnection" ? dialog : null;
	const editingConnection = dialog.kind === "editConnection" ? dialog.connection : null;
	const modelDialog: ModelDialog | null =
		dialog.kind === "addModel" || dialog.kind === "editModel" ? dialog : null;
	const accessDialog = dialog.kind === "access" ? dialog : null;
	const cacheRatesDialog = dialog.kind === "cacheRates" ? dialog : null;
	const challengeDialog = dialog.kind === "challenge" ? dialog : null;
	const challenge = challengeDialog?.challenge;
	const providers = useInstanceConnections(async () =>
		queryClient.invalidateQueries({ queryKey: adminListLlmModelsQueryKey() }),
	);
	const { selectedConnection, probedModels, invalidateModels, invalidateConnections } = providers;
	const capabilityProbe = useMutation({
		...adminProbeLlmModelCapabilitiesMutation(),
		// The test calls the provider, which can refuse the connection's key or accept it again.
		onSuccess: async () => Promise.all([invalidateModels(), invalidateConnections()]),
	});
	const modelsQuery = useQuery(adminListLlmModelsOptions());
	const allModels = modelsQuery.data ?? [];
	const modelCounts: Record<number, number> = {};
	for (const model of allModels) {
		modelCounts[model.connectionId] = (modelCounts[model.connectionId] ?? 0) + 1;
	}
	const modelsForSelectedConnection = allModels.filter(
		(m) => m.connectionId === selectedConnection?.id,
	);

	const workspacesRetry = readRetry(workspacesQuery);
	const workspaceOptions = (workspacesQuery.data ?? []).map((w) => ({
		id: w.id,
		displayName: w.displayName,
		workspaceSlug: w.workspaceSlug,
	}));

	const settings = useInstanceSettings();
	const confirmAccess = useRecentSignIn(challenge !== undefined, signInChoice);

	const askAgainIf = (origin: RouteDialog, error: unknown) => {
		const stepUp = stepUpChallengeOf(error);
		if (stepUp) {
			setDialog(challengedIf(origin, stepUp));
		}
	};

	// A write outlives the dialog it came from, which may be dismissed meanwhile, so its result is
	// applied only to that dialog: a later one is neither closed nor sent through a fresh sign-in.
	const saveConnectionForm = async (origin: RouteDialog, request: Promise<unknown>) => {
		try {
			await request;
			setDialog(closedIf(origin));
		} catch (error) {
			askAgainIf(origin, error);
		}
	};
	// A row action starts on the closed page. Any dialog opened before it settles, even one closed again
	// since, leaves a different closed page behind, so a late refusal asks nothing over it.
	const runConnectionAction = async (request: Promise<unknown>) => {
		const origin = dialog;
		try {
			await request;
		} catch (error) {
			askAgainIf(origin, error);
		}
	};

	const createModel = useMutation({ ...adminCreateLlmModelMutation() });
	const updateModel = useMutation({ ...adminUpdateLlmModelMutation() });
	const updatePrice = useMutation({ ...adminUpdateLlmModelPriceMutation() });
	const updateSharing = useMutation({
		...filedUnder(MODEL_WRITE_MUTATION_KEY, adminUpdateLlmModelSharingMutation()),
	});
	// The steps of one save run in order; as one mutation, its pending state covers the gaps between them.
	const saveModel = useMutation({
		mutationKey: MODEL_WRITE_MUTATION_KEY,
		mutationFn: async ({ connectionId, editing, body }: ModelSave) =>
			saveAdminLlmModelSafely({
				connectionId,
				editing,
				body,
				operations: {
					create: async (parentId, metadata) =>
						createModel.mutateAsync({ path: { connectionId: parentId }, body: metadata }),
					updateMetadata: async (id, metadata) =>
						updateModel.mutateAsync({ path: { id }, body: metadata }),
					updatePrice: async (id, price) => updatePrice.mutateAsync({ path: { id }, body: price }),
					updateSharing: async (id, sharing) =>
						updateSharing.mutateAsync({ path: { id }, body: sharing }),
				},
			}),
	});
	const deleteModel = useMutation({
		...filedUnder(MODEL_WRITE_MUTATION_KEY, adminDeleteLlmModelMutation()),
		onSuccess: () => {
			void invalidateModels();
			toast.success("Model deleted");
		},
		onError: (error) =>
			toast.error("We could not delete the model", { description: problemDetailOf(error) }),
	});

	const mutatingModelIds = usePendingMutationIds(MODEL_WRITE_MUTATION_KEY, (variables) =>
		pathNumber(variables, "id"),
	);
	const addingModelConnectionIds = usePendingMutationIds(
		MODEL_WRITE_MUTATION_KEY,
		creatingOnConnection,
	);

	// A form is busy only while its own subject saves: another row's write is not its business.
	const connectionFormSubmitting =
		editingConnection === null
			? providers.table.addDisabled
			: providers.table.pending.changes.has(editingConnection.id);
	const modelFormSubmitting =
		modelDialog?.kind === "editModel"
			? mutatingModelIds.has(modelDialog.model.id)
			: modelDialog !== null && addingModelConnectionIds.has(modelDialog.connectionId);

	// Awaited here rather than in call-level callbacks, which TanStack runs only for the latest call.
	const saveAccess = async (origin: AccessDialog, body: UpdateLlmModelSharingRequest) => {
		try {
			await updateSharing.mutateAsync({ path: { id: origin.model.id }, body });
			void invalidateModels();
			setDialog(closedIf(origin));
			toast.success("Workspace access updated");
		} catch (error) {
			toast.error("We could not update workspace access", { description: problemDetailOf(error) });
		}
	};

	// The save outlives its form, which may be dismissed meanwhile; its result closes only that form.
	const handleSaveModel = async (saved: ModelDialog, body: AdminLlmModelSaveBody) => {
		const editing = saved.kind === "editModel" ? saved.model : null;
		const connectionId = saved.kind === "editModel" ? saved.model.connectionId : saved.connectionId;
		try {
			const testError = await saveModel.mutateAsync({
				path: editing ? { id: editing.id } : { connectionId },
				connectionId,
				editing,
				body,
			});
			void invalidateModels();
			// A saved model can be tested, and the test says whether the provider accepts the key.
			void invalidateConnections();
			setDialog(closedIf(saved));
			toast.success(editing ? "Model updated" : "Model added");
			warnUntestedToolChoice(testError, "instance");
		} catch (error) {
			void invalidateModels();
			if (error instanceof AdminLlmModelSaveError && error.modelId != null) {
				toast.error("Model saved inactive, but setup is incomplete", {
					description: "Review the model and save again before activating it.",
				});
			} else {
				toast.error("We could not save the model", { description: problemDetailOf(error) });
			}
		}
	};

	const cacheRates = useCacheRates({
		dialog: cacheRatesDialog,
		onClose: () => setDialog(closedIf(cacheRatesDialog)),
		onSaved: invalidateModels,
	});
	const modelSection =
		selectedConnection && !modelsQuery.isError
			? ({
					connection: selectedConnection,
					workspaceOptions,
					models: modelsForSelectedConnection,
					loading: modelsQuery.isLoading,
					mutatingIds: mutatingModelIds,
					addDisabled: addingModelConnectionIds.has(selectedConnection.id),
					onAdd: () => setDialog({ kind: "addModel", connectionId: selectedConnection.id }),
					onEdit: (model) => setDialog({ kind: "editModel", model }),
					onManageAccess: (model) => setDialog({ kind: "access", model }),
					onCompleteCacheRates: (model) => setDialog({ kind: "cacheRates", model }),
					onDelete: (model) => {
						deleteModel.mutate({ path: { id: model.id } });
					},
				} satisfies AdminLlmModelsSectionProps)
			: undefined;
	const connectionsTable = {
		...providers.table,
		modelCounts: modelsQuery.isSuccess ? modelCounts : undefined,
		onEdit: (connection) => {
			providers.setProbedModels({ connectionId: connection.id, models: [] });
			setDialog({ kind: "editConnection", connection });
		},
		onToggleEnabled: (connection, enabled) => {
			void runConnectionAction(
				providers.toggle({ path: { id: connection.id }, body: { enabled } }),
			);
		},
		onDelete: (connection) => {
			void runConnectionAction(providers.remove({ path: { id: connection.id } }));
		},
		onAdd: () => {
			providers.setProbedModels({ connectionId: null, models: [] });
			setDialog({ kind: "addConnection" });
		},
	} satisfies AdminLlmConnectionsTableProps;
	return {
		connectionsTable,
		connectionsReady: providers.ready,
		models: modelSection,
		modelsFailure:
			selectedConnection && modelsQuery.isError
				? { error: modelsQuery.error, ...readRetry(modelsQuery) }
				: undefined,
		...settings,
		connectionForm: {
			open: connectionDialog !== null,
			onOpenChange: (open) => {
				if (!open) {
					setDialog(closedIf(connectionDialog));
					providers.setProbedModels(null);
				}
			},
			editing: editingConnection,
			pending: connectionFormSubmitting,
			onCreate: (body: CreateLlmConnectionRequest) => {
				void saveConnectionForm(dialog, providers.create({ body }));
			},
			onUpdate: (id, body: UpdateLlmConnectionRequest) => {
				void saveConnectionForm(dialog, providers.update({ path: { id }, body }));
			},
			onProbe: (request, callbacks) => {
				providers.probeDraft(
					{ body: request },
					{
						onSuccess: callbacks.onSuccess,
						onError: (error) =>
							callbacks.onError(problemDetailOf(error, "The provider did not answer.")),
					},
				);
			},
			onProbeSaved: (id, callbacks) => {
				providers.probeSaved(
					{ path: { id } },
					{
						onSuccess: callbacks.onSuccess,
						onError: (error) =>
							callbacks.onError(problemDetailOf(error, "The provider did not answer.")),
					},
				);
			},
			onProbed: (models) =>
				providers.setProbedModels({ connectionId: editingConnection?.id ?? null, models }),
		} satisfies AdminLlmConnectionFormDialogProps,
		modelForm: {
			open: modelDialog !== null,
			onOpenChange: (open) => {
				if (!open) {
					capabilityProbe.reset();
					setDialog(closedIf(modelDialog));
				}
			},
			editing: modelDialog?.kind === "editModel" ? modelDialog.model : null,
			capabilities:
				modelDialog?.kind === "editModel" &&
				providers.connections.some(
					(connection) =>
						connection.id === modelDialog.model.connectionId &&
						connection.apiProtocol !== "anthropic-messages",
				)
					? {
							supported: allModels.find((model) => model.id === modelDialog.model.id)
								?.forcedToolChoice,
							test: toolChoiceTestState(modelDialog.model.id, capabilityProbe, "instance"),
							onProbe: () => capabilityProbe.mutate({ path: { id: modelDialog.model.id } }),
						}
					: undefined,
			workspaceOptions,
			probedModelIds:
				probedModels && selectedConnection && probedModels.connectionId === selectedConnection.id
					? probedModels.models
					: [],
			pending: modelFormSubmitting,
			onSave: (body) => {
				if (modelDialog !== null) {
					void handleSaveModel(modelDialog, body);
				}
			},
		} satisfies AdminLlmModelFormDialogProps,
		access: {
			open: accessDialog !== null,
			onOpenChange: (open) => {
				if (!open) {
					setDialog(closedIf(accessDialog));
				}
			},
			model: accessDialog?.model ?? null,
			workspaceOptions,
			isLoadingWorkspaces: workspacesQuery.isLoading,
			workspacesError: workspacesQuery.error,
			workspacesRetryPending: workspacesRetry.pending,
			onRetryWorkspaces: workspacesRetry.onRetry,
			pending: accessDialog !== null && mutatingModelIds.has(accessDialog.model.id),
			onSave: (body) => {
				if (accessDialog !== null) {
					void saveAccess(accessDialog, body);
				}
			},
		} satisfies AdminLlmModelAccessDialogProps,
		cacheRates,
		confirmation: {
			open: challenge !== undefined,
			onOpenChange: (open) => {
				if (!open) {
					setDialog(closedIf(challengeDialog));
				}
			},
			maxAgeSeconds: challenge?.maxAgeSeconds,
			...confirmAccess,
		} satisfies ConfirmAccessDialogProps,
	};
}

/** The most prices one read can list. */
const PRICES_PER_READ = 100;

function useCacheRates({
	dialog,
	onClose,
	onSaved,
}: {
	dialog: CacheRatesDialogState | null;
	onClose: () => void;
	onSaved: () => Promise<unknown>;
}) {
	const queryClient = useQueryClient();
	const modelId = dialog?.model.id;
	const pricesQuery = useQuery({
		...adminListIncompleteLlmModelPricesOptions({
			path: { id: modelId ?? 0 },
			query: { size: PRICES_PER_READ },
		}),
		enabled: modelId !== undefined,
		// An edit of the model can start or end a price, so an earlier list is not shown again.
		gcTime: 0,
	});
	const completePrice = useMutation({
		...filedUnder(PRICE_WRITE_MUTATION_KEY, adminCompleteLlmModelPriceMutation()),
		onSuccess: () => {
			void onSaved();
			toast.success("Cache rates saved");
		},
		onError: (error) =>
			toast.error("We could not save the cache rates", { description: problemDetailOf(error) }),
		// After a refusal too: another admin can have filled the rate meanwhile.
		onSettled: async (_data, _error, { path }) =>
			queryClient.invalidateQueries({
				queryKey: adminListIncompleteLlmModelPricesQueryKey({
					path: { id: path.id },
					query: { size: PRICES_PER_READ },
				}),
			}),
	});
	const savingPriceIds = usePendingMutationIds(PRICE_WRITE_MUTATION_KEY, (variables) =>
		pathNumber(variables, "priceId"),
	);

	return {
		open: dialog !== null,
		onOpenChange: (open) => {
			if (!open) {
				onClose();
			}
		},
		model: dialog?.model ?? null,
		prices: panelState(pricesQuery, (page) => ({
			status: "ready" as const,
			prices: page.content,
			total: page.totalElements,
		})),
		savingPriceIds,
		onSave: (price, body) => {
			if (modelId !== undefined) {
				completePrice.mutate({ path: { id: modelId, priceId: price.id }, body });
			}
		},
	} satisfies AdminLlmModelCacheRatesDialogProps;
}
