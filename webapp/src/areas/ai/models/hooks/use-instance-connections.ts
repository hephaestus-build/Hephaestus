import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import {
	adminCreateLlmConnectionMutation,
	adminDeleteLlmConnectionMutation,
	adminGetPersonalAiSettingsQueryKey,
	adminListLlmConnectionsOptions,
	adminListLlmConnectionsQueryKey,
	adminProbeLlmConnectionDraftMutation,
	adminProbeLlmConnectionMutation,
	adminUpdateLlmConnectionMutation,
} from "@/api/@tanstack/react-query.gen";

import type { LlmConnection } from "@/api/types.gen";
import { reportConnectionError } from "@/areas/ai/models/forms/report-connection-error";
import {
	filedUnder,
	pathNumber,
	usePendingMutationIds,
} from "@/lib/hooks/use-pending-mutation-ids";
import { panelState } from "@/lib/panel-state";
import { toast } from "@/lib/toast";

const CONNECTION_TOGGLE_MUTATION_KEY = ["adminToggleLlmConnection"];
const CONNECTION_WRITE_MUTATION_KEY = ["adminWriteLlmConnection"];

export function useInstanceConnections(refreshCatalog: () => Promise<void>) {
	const queryClient = useQueryClient();
	const [selectedConnectionId, setSelectedConnectionId] = useState<number | null>(null);

	const [probedModels, setProbedModels] = useState<{
		connectionId: number | null;
		models: string[];
	} | null>(null);

	const connectionsQuery = useQuery(adminListLlmConnectionsOptions());
	const connections = connectionsQuery.data ?? [];
	const selectedConnection =
		connections.find((c) => c.id === selectedConnectionId) ?? connections[0];

	const invalidateConnections = async () =>
		queryClient.invalidateQueries({ queryKey: adminListLlmConnectionsQueryKey() });
	// Whether a model can answer outside a workspace follows every edit of a model or its connection.
	const invalidateModels = async () =>
		Promise.all([
			refreshCatalog(),
			queryClient.invalidateQueries({ queryKey: adminGetPersonalAiSettingsQueryKey() }),
		]);

	const createConnection = useMutation({
		...adminCreateLlmConnectionMutation(),
		onSuccess: (created) => {
			void invalidateConnections();
			setSelectedConnectionId(created.id);
			// Models fetched in the add form belong to the connection it created; another form's stay.
			setProbedModels((current) =>
				current?.connectionId === null
					? { connectionId: created.id, models: current.models }
					: current,
			);
			toast.success("Provider added");
		},
		onError: (error) => reportConnectionError(error, "We could not add the provider"),
	});

	const connectionUpdate = {
		...adminUpdateLlmConnectionMutation(),
		onSuccess: () => {
			// A model's readiness depends on its connection being on, and the server decides it.
			void invalidateConnections();
			void invalidateModels();
			toast.success("Provider updated");
		},
		onError: (error: unknown) => reportConnectionError(error, "We could not update the provider"),
	};
	const updateConnection = useMutation(filedUnder(CONNECTION_WRITE_MUTATION_KEY, connectionUpdate));
	const toggleConnection = useMutation(
		filedUnder(CONNECTION_TOGGLE_MUTATION_KEY, connectionUpdate),
	);

	const deleteConnection = useMutation({
		...filedUnder(CONNECTION_WRITE_MUTATION_KEY, adminDeleteLlmConnectionMutation()),
		onSuccess: (_data, variables) => {
			void invalidateConnections();
			void invalidateModels();
			if (variables.path.id === selectedConnectionId) {
				setSelectedConnectionId(null);
			}
			toast.success("Provider deleted");
		},
		onError: (error) => reportConnectionError(error, "We could not delete the provider"),
	});

	const togglingIds = usePendingMutationIds(CONNECTION_TOGGLE_MUTATION_KEY, (variables) =>
		pathNumber(variables, "id"),
	);
	const mutatingConnectionIds = usePendingMutationIds(CONNECTION_WRITE_MUTATION_KEY, (variables) =>
		pathNumber(variables, "id"),
	);

	const probeDraft = useMutation({ ...adminProbeLlmConnectionDraftMutation() });
	const probeSaved = useMutation({ ...adminProbeLlmConnectionMutation() });

	return {
		table: {
			state: panelState(connectionsQuery, (data) => ({
				status: "ready" as const,
				connections: data,
			})),
			pending: { changes: mutatingConnectionIds, toggles: togglingIds },
			addDisabled: createConnection.isPending,
			selectedId: selectedConnection?.id ?? null,
			onSelect: (connection: LlmConnection) => {
				setSelectedConnectionId(connection.id);
			},
		},
		ready: connectionsQuery.isSuccess,
		connections,
		selectedConnection,
		probedModels,
		setProbedModels,
		invalidateConnections,
		invalidateModels,
		create: createConnection.mutateAsync,
		update: updateConnection.mutateAsync,
		toggle: toggleConnection.mutateAsync,
		remove: deleteConnection.mutateAsync,
		probeDraft: probeDraft.mutate,
		probeSaved: probeSaved.mutate,
	};
}
