import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";
import {
	toolChoiceTestState,
	warnUntestedToolChoice,
} from "@/areas/ai-models/lib/llm-tool-choice-test";
import { reportConnectionError } from "@/areas/ai-models/lib/report-connection-error";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { toast } from "@/lib/toast";
import {
	requireWorkspaceAdmin,
	workspaceAdminAccess,
} from "@/routes/_authenticated/w/$workspaceSlug/-require-workspace-admin";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import {
	getLlmUsageReportOptions,
	listRecentModelUsageOptions,
	listWorkspaceConfigAuditEventsOptions,
	getLlmUsageReportQueryKey,
	getMemberOnboardingOptions,
	getWorkspaceOptions,
	listModelAssignmentsOptions,
	listModelAssignmentsQueryKey,
	workspaceCreateLlmConnectionMutation,
	workspaceCreateLlmModelMutation,
	workspaceDeleteLlmConnectionMutation,
	workspaceDeleteLlmModelMutation,
	workspaceGetLlmSettingsOptions,
	workspaceListAvailableLlmModelsOptions,
	workspaceListAvailableLlmModelsQueryKey,
	workspaceListLlmConnectionsOptions,
	workspaceListLlmConnectionsQueryKey,
	workspaceListLlmModelsOptions,
	workspaceListLlmModelsQueryKey,
	workspaceProbeLlmConnectionMutation,
	workspaceProbeLlmModelCapabilitiesMutation,
	workspaceUpdateLlmConnectionMutation,
	workspaceUpdateLlmModelMutation,
} from "@/api/@tanstack/react-query.gen";
import { assignModel, removeModelAssignment } from "@/api/sdk.gen";
import type {
	ModelAssignmentRequest,
	WorkspaceLlmConnection,
	WorkspaceLlmModel,
} from "@/api/types.gen";
import { currentMonthUtc } from "@/areas/ai-models/admin/usage/usage-utils";
import {
	ModelAssignmentsPage,
	type BindingTarget,
	type BindingWrite,
	bindingTargetKey,
} from "@/areas/ai-models/admin/workspace-llm/ModelAssignmentsPage";
import { WorkspaceLlmConnectionFormDialog } from "@/areas/ai-models/admin/workspace-llm/WorkspaceLlmConnectionFormDialog";
import { WorkspaceLlmModelFormDialog } from "@/areas/ai-models/admin/workspace-llm/WorkspaceLlmModelFormDialog";
import {
	type ProviderPanelState,
	type ProviderTestResult,
	WorkspaceLlmProviderPanel,
} from "@/areas/ai-models/admin/workspace-llm/WorkspaceLlmProviderPanel";
import { actorDisplay, changeSummary } from "@/areas/operations/admin/audit/config-audit-format";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import {
	UNKNOWN_DATA_HANDLING_DEF,
	DATA_HANDLING_DEFS,
	DATA_HANDLING_TIERS,
	type DataHandlingTier,
} from "@/components/practice-vocabulary/data-handling-defs";
import {
	UNKNOWN_MODEL_PURPOSE_DEF,
	MODEL_PURPOSE_DEFS,
	MODEL_PURPOSES,
	isModelPurpose,
} from "@/components/practice-vocabulary/model-purpose-defs";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { filedUnder, pathNumber, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { isRecord } from "@/lib/is-record";
import { workspaceAdminHead } from "@/lib/page-title";
import { combineReadFailures, failedReadInFlight, type LoadState } from "@/lib/panel-state";
import {
	problemIsRetryable,
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { useSearchState } from "@/lib/search-params";

const modelsSearchSchema = z.object({
	purpose: z.enum(MODEL_PURPOSES).optional().catch(undefined),
});

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/models/")({
	staticData: { workspaceAccess: workspaceAdminAccess },
	beforeLoad: requireWorkspaceAdmin,
	head: workspaceAdminHead(PAGE_LABELS["workspace-ai-models"]),
	validateSearch: modelsSearchSchema,
	remountDeps: ({ params }) => params.workspaceSlug,
	component: ModelsContainer,
});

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

function isRefusal(error: unknown): boolean {
	return !problemIsRetryable(error);
}

function ModelsContainer() {
	const { workspaceSlug } = Route.useParams();
	const { purpose: focusPurpose } = Route.useSearch();
	const setSearch = useSearchState();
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
	const recentOptions = listRecentModelUsageOptions({ path: { workspaceSlug } });
	const recent = useQuery(recentOptions);
	const auditOptions = listWorkspaceConfigAuditEventsOptions({
		path: { workspaceSlug },
		query: { size: 1, entityType: ["MODEL_ASSIGNMENT", "WORKSPACE_LLM_MODEL"] },
	});
	const audit = useQuery(auditOptions);
	const lastChange = audit.isError ? undefined : audit.data?.content[0];
	useQueryReadRefusal(recentOptions.queryKey, recent.isError, recent.error);
	useQueryReadRefusal(auditOptions.queryKey, audit.isError, audit.error);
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
			queryClient.invalidateQueries(auditOptions),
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
			toast.success(
				`Assignment saved for ${definitionFor(MODEL_PURPOSE_DEFS, target.purpose, UNKNOWN_MODEL_PURPOSE_DEF).title}`,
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
	return (
		<ModelAssignmentsPage
			workspaceSlug={workspaceSlug}
			state={pageState}
			refreshFailure={refreshFailure}
			bindings={bindingsQuery.data ?? []}
			availableModels={availableModelsQuery.data ?? []}
			practicesEnabled={workspaceQuery.data?.practicesEnabled ?? false}
			ownProviderAllowed={llmSettingsQuery.data?.ownProviderAllowed ?? false}
			providerPanel={
				<WorkspaceProviders
					workspaceSlug={workspaceSlug}
					ownProviderAllowed={llmSettingsQuery.data?.ownProviderAllowed ?? false}
					onWrite={invalidateBindings}
				/>
			}
			usage={usageQuery.data}
			recentUsage={recent.isError ? undefined : recent.data}
			lastChange={
				lastChange && {
					id: lastChange.id,
					occurredAt: lastChange.occurredAt,
					actor: actorDisplay(lastChange).primary,
					summary: changeSummary(lastChange),
				}
			}
			historyFailure={combineReadFailures([recent, audit], isRefusal)}
			focusPurpose={focusPurpose}
			onFocusPurposeClosed={() => {
				void setSearch((previous) => ({ ...previous, purpose: undefined }), { replace: true });
			}}
			pendingWrites={pendingWrites}
			saveRevisions={saveRevisions}
			saveErrors={saveErrors}
			onSave={(target, body) => {
				setSaveError(target, undefined);
				saveBinding.mutate({ target, body });
			}}
			onTurnOff={(target) => {
				setSaveError(target, undefined);
				clearBinding.mutate({ target });
			}}
		/>
	);
}

// Key pending writes by row so concurrent requests cannot clear another row's busy state.
const PROBE_MUTATION_KEY = ["workspaceProbeLlmConnection"];
const MODEL_WRITE_MUTATION_KEY = ["workspaceWriteLlmModel"];
const MODEL_CREATE_MUTATION_KEY = ["workspaceCreateLlmModel"];
const CONNECTION_WRITE_MUTATION_KEY = ["workspaceWriteLlmConnection"];

const idOf = (variables: unknown) => pathNumber(variables, "id");
const connectionIdOf = (variables: unknown) => pathNumber(variables, "connectionId");

/**
 * What an open form edits. Each opening is a new object, so a save that finishes after its form was
 * dismissed finds a different subject and leaves the form now open alone. A request for a fresh
 * sign-in takes the place of the connection form it came from rather than stacking on it.
 */
type ConnectionForm =
	| { kind: "create" }
	| { kind: "edit"; connection: WorkspaceLlmConnection }
	| { kind: "challenge"; challenge: StepUpChallenge };
type ModelForm =
	| { kind: "create"; connectionId: number }
	| { kind: "edit"; model: WorkspaceLlmModel };

/** Closes the form only if it still shows the subject that was saved. */
function closedIf<T>(saved: T | null) {
	return function closeSaved(current: T | null) {
		return current === saved ? null : current;
	};
}

/** Asks for a fresh sign-in only if the form that sent the refused save is still open. */
function challengedIf(saved: ConnectionForm | null, challenge: StepUpChallenge) {
	return function askSaved(current: ConnectionForm | null): ConnectionForm | null {
		return current === saved ? { kind: "challenge", challenge } : current;
	};
}

interface WorkspaceProvidersProps {
	workspaceSlug: string;
	ownProviderAllowed: boolean;
	onWrite: () => Promise<unknown>;
}

function WorkspaceProviders({
	workspaceSlug,
	ownProviderAllowed,
	onWrite,
}: WorkspaceProvidersProps) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug };
	const capabilityProbe = useMutation({
		...workspaceProbeLlmModelCapabilitiesMutation(),
		// The test calls the provider, which can refuse the connection's key or accept it again.
		onSuccess: async () =>
			Promise.all([
				queryClient.invalidateQueries({ queryKey: workspaceListLlmModelsQueryKey({ path }) }),
				queryClient.invalidateQueries({ queryKey: workspaceListLlmConnectionsQueryKey({ path }) }),
			]),
	});

	const modelWriteKey = [...MODEL_WRITE_MUTATION_KEY, workspaceSlug];
	const connectionWriteKey = [...CONNECTION_WRITE_MUTATION_KEY, workspaceSlug];
	const probeKey = [...PROBE_MUTATION_KEY, workspaceSlug];
	const modelCreateKey = [...MODEL_CREATE_MUTATION_KEY, workspaceSlug];
	const [connectionForm, setConnectionForm] = useState<ConnectionForm | null>(null);
	const [modelForm, setModelForm] = useState<ModelForm | null>(null);
	// The instance can withdraw registration while the page is open; a refused create says so.
	const [registrationRefused, setRegistrationRefused] = useState(false);
	const [testResults, setTestResults] = useState(() => new Map<number, ProviderTestResult>());

	const connectionsOptions = workspaceListLlmConnectionsOptions({ path });
	const connectionsQuery = useQuery(connectionsOptions);
	useQueryReadRefusal(
		connectionsOptions.queryKey,
		connectionsQuery.isError,
		connectionsQuery.error,
	);
	const connections = connectionsQuery.data ?? [];
	const modelsOptions = workspaceListLlmModelsOptions({ path });
	const modelsQuery = useQuery({ ...modelsOptions, enabled: connections.length > 0 });
	useQueryReadRefusal(modelsOptions.queryKey, modelsQuery.isError, modelsQuery.error);
	// A refused connection read clears the cached connections while the models read can still run.
	const failure = combineReadFailures(
		[
			connectionsQuery,
			connections.length > 0 || failedReadInFlight(modelsQuery) ? modelsQuery : undefined,
		],
		isRefusal,
	);
	const loaded =
		connectionsQuery.data !== undefined &&
		(connections.length === 0 || modelsQuery.data !== undefined);
	const refused = failure !== undefined && isRefusal(failure.error);
	const blockingFailure = failure !== undefined && (!loaded || refused);
	if (refused && !failure.pending && (connectionForm !== null || modelForm !== null)) {
		setConnectionForm(null);
		setModelForm(null);
	}

	const invalidateProviders = async () =>
		Promise.all([
			queryClient.invalidateQueries({ queryKey: workspaceListLlmConnectionsQueryKey({ path }) }),
			queryClient.invalidateQueries({ queryKey: workspaceListLlmModelsQueryKey({ path }) }),
			queryClient.invalidateQueries({
				queryKey: workspaceListAvailableLlmModelsQueryKey({ path }),
			}),
			queryClient.invalidateQueries({ queryKey: getLlmUsageReportQueryKey({ path }) }),
			onWrite(),
		]);

	const createConnection = useMutation({
		...workspaceCreateLlmConnectionMutation(),
		onSuccess: () => {
			void invalidateProviders();
			toast.success("Provider connected");
		},
		onError: (error) => {
			// A refusal that asks for a fresh sign-in is also a 403, but registration stays open.
			if (problemStatusOf(error) === 403 && stepUpChallengeOf(error) === undefined) {
				setRegistrationRefused(true);
			}
			reportConnectionError(error, "We could not connect your provider");
		},
	});
	const updateConnection = useMutation({
		...filedUnder(connectionWriteKey, workspaceUpdateLlmConnectionMutation()),
		onSuccess: () => {
			void invalidateProviders();
			toast.success("Provider updated");
		},
		onError: (error) => reportConnectionError(error, "We could not update your provider"),
	});
	const deleteConnection = useMutation({
		...filedUnder(connectionWriteKey, workspaceDeleteLlmConnectionMutation()),
		onSuccess: () => {
			void invalidateProviders();
			toast.success("Provider disconnected");
		},
		onError: (error) =>
			toast.error("We could not disconnect your provider", { description: problemDetailOf(error) }),
	});
	const setTestResult = (id: number, result: ProviderTestResult | undefined) =>
		setTestResults((current) => {
			const next = new Map(current);
			if (result === undefined) {
				next.delete(id);
			} else {
				next.set(id, result);
			}
			return next;
		});
	const probeConnection = useMutation({
		...filedUnder(probeKey, workspaceProbeLlmConnectionMutation()),
		onSuccess: (result, variables) =>
			setTestResult(variables.path.id, { status: "answered", result }),
		onError: (error, variables) =>
			setTestResult(variables.path.id, {
				status: "failed",
				message: problemDetailOf(error, "We could not reach the provider."),
			}),
	});

	const createModel = useMutation({
		...filedUnder(modelCreateKey, workspaceCreateLlmModelMutation()),
		onSuccess: (created) => {
			void invalidateProviders();
			toast.success("Model added");
			warnUntestedToolChoice(created.toolChoiceTestError, "workspace");
		},
		onError: (error) => {
			if (problemStatusOf(error) === 403) {
				setRegistrationRefused(true);
			}
			toast.error("We could not add the model", { description: problemDetailOf(error) });
		},
	});
	const updateModel = useMutation({
		...filedUnder(modelWriteKey, workspaceUpdateLlmModelMutation()),
		onSuccess: (updated) => {
			void invalidateProviders();
			toast.success("Model updated");
			warnUntestedToolChoice(updated.toolChoiceTestError, "workspace");
		},
		onError: (error) =>
			toast.error("We could not update the model", { description: problemDetailOf(error) }),
	});
	const deleteModel = useMutation({
		...filedUnder(modelWriteKey, workspaceDeleteLlmModelMutation()),
		onSuccess: () => {
			void invalidateProviders();
			toast.success("Model deleted");
		},
		onError: (error) =>
			toast.error("We could not delete the model", { description: problemDetailOf(error) }),
	});

	const testingConnectionIds = usePendingMutationIds(probeKey, idOf);
	const writingConnectionIds = usePendingMutationIds(connectionWriteKey, idOf);
	const writingModelIds = usePendingMutationIds(modelWriteKey, idOf);
	const addingModelConnectionIds = usePendingMutationIds(modelCreateKey, connectionIdOf);

	// A form is busy only while its own subject saves: another row's write is not its business.
	const connectionFormSubmitting =
		connectionForm?.kind === "edit"
			? writingConnectionIds.has(connectionForm.connection.id)
			: createConnection.isPending;
	const modelFormSubmitting =
		modelForm?.kind === "edit"
			? writingModelIds.has(modelForm.model.id)
			: modelForm !== null && addingModelConnectionIds.has(modelForm.connectionId);
	// The save outlives its form, which may be dismissed meanwhile; its result closes only that form.
	// Each mutation's own onError reports a failure, so the form stays open on it, unless the server
	// asks for a fresh sign-in first.
	const saveConnectionForm = async (saved: ConnectionForm | null, request: Promise<unknown>) => {
		try {
			await request;
			setConnectionForm(closedIf(saved));
		} catch (error: unknown) {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp !== undefined) {
				setConnectionForm(challengedIf(saved, stepUp));
			}
		}
	};
	const saveModelForm = (saved: ModelForm | null, request: Promise<unknown>) => {
		void request.then(() => setModelForm(closedIf(saved))).catch(() => undefined);
	};

	const challengeForm = connectionForm?.kind === "challenge" ? connectionForm : null;
	const confirmAccess = useConfirmAccess(challengeForm !== null);
	const connectionFormOpen = connectionForm !== null && challengeForm === null;

	const refreshFailure = blockingFailure ? undefined : failure;
	const formOpen = connectionFormOpen || modelForm !== null;
	const refreshNotice =
		failure === undefined ? undefined : (
			<QueryErrorAlert
				error={failure.error}
				title="We could not refresh your AI providers"
				pending={failure.pending}
				onRetry={failure.onRetry}
			/>
		);
	let providersState: ProviderPanelState = { status: "loading" };
	if (blockingFailure) {
		providersState = formOpen ? { status: "loading" } : failure;
	} else if (loaded) {
		providersState = {
			status: "ready",
			connections,
			models: modelsQuery.data ?? [],
			refreshFailure: formOpen ? undefined : refreshFailure,
		};
	}

	return (
		<>
			<WorkspaceLlmProviderPanel
				state={providersState}
				registrationAllowed={ownProviderAllowed && !registrationRefused}
				testResults={testResults}
				testingConnectionIds={testingConnectionIds}
				writingConnectionIds={writingConnectionIds}
				writingModelIds={writingModelIds}
				addingConnection={createConnection.isPending}
				addingModelConnectionIds={addingModelConnectionIds}
				onAddConnection={() => setConnectionForm({ kind: "create" })}
				onEditConnection={(connection) => setConnectionForm({ kind: "edit", connection })}
				onTestConnection={(connection) => {
					setTestResult(connection.id, undefined);
					probeConnection.mutate({ path: { workspaceSlug, id: connection.id } });
				}}
				onDisconnect={(connection) =>
					deleteConnection.mutate({ path: { workspaceSlug, id: connection.id } })
				}
				onAddModel={(connection) => setModelForm({ kind: "create", connectionId: connection.id })}
				onEditModel={(model) => setModelForm({ kind: "edit", model })}
				onDeleteModel={(model) => deleteModel.mutate({ path: { workspaceSlug, id: model.id } })}
			/>
			<WorkspaceLlmConnectionFormDialog
				open={connectionFormOpen}
				notice={refreshNotice}
				onOpenChange={(open) => {
					if (!open) {
						setConnectionForm(null);
					}
				}}
				editing={connectionForm?.kind === "edit" ? connectionForm.connection : null}
				pending={connectionFormSubmitting}
				onCreate={(body) => {
					void saveConnectionForm(connectionForm, createConnection.mutateAsync({ path, body }));
				}}
				onUpdate={(id, body) => {
					void saveConnectionForm(
						connectionForm,
						updateConnection.mutateAsync({ path: { workspaceSlug, id }, body }),
					);
				}}
			/>
			<WorkspaceLlmModelFormDialog
				open={modelForm !== null}
				notice={refreshNotice}
				onOpenChange={(open) => {
					if (!open) {
						capabilityProbe.reset();
						setModelForm(null);
					}
				}}
				editing={modelForm?.kind === "edit" ? modelForm.model : null}
				capabilities={
					modelForm?.kind === "edit" &&
					connections.some(
						(connection) =>
							connection.id === modelForm.model.connectionId &&
							connection.apiProtocol !== "anthropic-messages",
					)
						? {
								supported: modelsQuery.data?.find((model) => model.id === modelForm.model.id)
									?.forcedToolChoice,
								test: toolChoiceTestState(modelForm.model.id, capabilityProbe, "workspace"),
								onProbe: () =>
									capabilityProbe.mutate({ path: { workspaceSlug, id: modelForm.model.id } }),
							}
						: undefined
				}
				pending={modelFormSubmitting}
				onCreate={(body) => {
					if (modelForm?.kind !== "create") {
						return;
					}
					saveModelForm(
						modelForm,
						createModel.mutateAsync({
							path: { workspaceSlug, connectionId: modelForm.connectionId },
							body,
						}),
					);
				}}
				onUpdate={(id, body) =>
					saveModelForm(modelForm, updateModel.mutateAsync({ path: { workspaceSlug, id }, body }))
				}
			/>
			<ConfirmAccessDialog
				open={challengeForm !== null}
				onOpenChange={(open) => {
					if (!open) {
						setConnectionForm(closedIf<ConnectionForm>(challengeForm));
					}
				}}
				maxAgeSeconds={challengeForm?.challenge.maxAgeSeconds}
				{...confirmAccess}
			/>
		</>
	);
}
