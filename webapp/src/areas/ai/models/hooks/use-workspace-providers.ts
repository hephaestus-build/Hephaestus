import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	getLlmUsageReportQueryKey,
	workspaceCreateLlmConnectionMutation,
	workspaceCreateLlmModelMutation,
	workspaceDeleteLlmConnectionMutation,
	workspaceDeleteLlmModelMutation,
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
import type { WorkspaceLlmConnection, WorkspaceLlmModel } from "@/api/types.gen";
import type { WorkspaceLlmConnectionFormDialogProps } from "@/areas/ai/models/admin/workspace-llm/WorkspaceLlmConnectionFormDialog";
import type { WorkspaceLlmModelFormDialogProps } from "@/areas/ai/models/admin/workspace-llm/WorkspaceLlmModelFormDialog";
import type {
	WorkspaceLlmProviderPanelProps,
	ProviderPanelState,
	ProviderTestResult,
} from "@/areas/ai/models/admin/workspace-llm/WorkspaceLlmProviderPanel";
import {
	toolChoiceTestState,
	warnUntestedToolChoice,
} from "@/areas/ai/models/forms/llm-tool-choice-test";
import { reportConnectionError } from "@/areas/ai/models/forms/report-connection-error";
import type { ConfirmAccessDialogProps } from "@/components/patterns/access/ConfirmAccessDialog";
import { signInChoice } from "@/domain/integrations/login";
import {
	filedUnder,
	pathNumber,
	usePendingMutationIds,
} from "@/lib/hooks/use-pending-mutation-ids";
import { combineReadFailures, failedReadInFlight } from "@/lib/panel-state";
import {
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useRecentSignIn } from "@/runtime/auth/use-recent-sign-in";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { isRefusal } from "./read-refusal";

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

export interface WorkspaceProvidersProps {
	workspaceSlug: string;
	ownProviderAllowed: boolean;
	onWrite: () => Promise<unknown>;
}

export function useWorkspaceProviders({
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
	const confirmAccess = useRecentSignIn(challengeForm !== null, signInChoice);
	const connectionFormOpen = connectionForm !== null && challengeForm === null;

	const refreshFailure = blockingFailure ? undefined : failure;
	const formOpen = connectionFormOpen || modelForm !== null;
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

	return {
		failure,
		panel: {
			state: providersState,
			registrationAllowed: ownProviderAllowed && !registrationRefused,
			testResults,
			testingConnectionIds,
			writingConnectionIds,
			writingModelIds,
			addingConnection: createConnection.isPending,
			addingModelConnectionIds,
			onAddConnection: () => setConnectionForm({ kind: "create" }),
			onEditConnection: (connection) => setConnectionForm({ kind: "edit", connection }),
			onTestConnection: (connection) => {
				setTestResult(connection.id, undefined);
				probeConnection.mutate({ path: { workspaceSlug, id: connection.id } });
			},
			onDisconnect: (connection) =>
				deleteConnection.mutate({ path: { workspaceSlug, id: connection.id } }),
			onAddModel: (connection) => setModelForm({ kind: "create", connectionId: connection.id }),
			onEditModel: (model) => setModelForm({ kind: "edit", model }),
			onDeleteModel: (model) => deleteModel.mutate({ path: { workspaceSlug, id: model.id } }),
		} satisfies WorkspaceLlmProviderPanelProps,
		connectionForm: {
			open: connectionFormOpen,
			onOpenChange: (open) => {
				if (!open) {
					setConnectionForm(null);
				}
			},
			editing: connectionForm?.kind === "edit" ? connectionForm.connection : null,
			pending: connectionFormSubmitting,
			onCreate: (body) => {
				void saveConnectionForm(connectionForm, createConnection.mutateAsync({ path, body }));
			},
			onUpdate: (id, body) => {
				void saveConnectionForm(
					connectionForm,
					updateConnection.mutateAsync({ path: { workspaceSlug, id }, body }),
				);
			},
		} satisfies WorkspaceLlmConnectionFormDialogProps,
		modelForm: {
			open: modelForm !== null,
			onOpenChange: (open) => {
				if (!open) {
					capabilityProbe.reset();
					setModelForm(null);
				}
			},
			editing: modelForm?.kind === "edit" ? modelForm.model : null,
			capabilities:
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
					: undefined,
			pending: modelFormSubmitting,
			onCreate: (body) => {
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
			},
			onUpdate: (id, body) =>
				saveModelForm(modelForm, updateModel.mutateAsync({ path: { workspaceSlug, id }, body })),
		} satisfies WorkspaceLlmModelFormDialogProps,
		confirmation: {
			open: challengeForm !== null,
			onOpenChange: (open) => {
				if (!open) {
					setConnectionForm(closedIf<ConnectionForm>(challengeForm));
				}
			},
			maxAgeSeconds: challengeForm?.challenge.maxAgeSeconds,
			...confirmAccess,
		} satisfies ConfirmAccessDialogProps,
	};
}
