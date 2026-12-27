import { Plug, Plus } from "lucide-react";
import { useId, useState } from "react";
import { CurrentList, CurrentListItem } from "@/components/ui/current-list";
import type { PanelState } from "@/lib/panel-state";

import type { LlmConnection } from "@/api/types.gen";
import { LlmKeyRefusedAlert } from "@/areas/ai-models/admin/llm/LlmKeyRefusedAlert";
import {
	PROVIDER_PRESET_LABELS,
	presetForConnection,
} from "@/areas/ai-models/lib/llm-provider-type";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { EditDeleteActions } from "@/components/patterns/forms/EditDeleteActions";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Switch } from "@/components/ui/switch";
import {
	TableSkeleton,
	Table,
	TableBody,
	TableCaption,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";

export interface AdminLlmConnectionsTableProps {
	state: PanelState<{ connections: LlmConnection[] }>;
	/** Without a model count the admin cannot confirm how many models a change would stop. */
	modelCounts: Record<number, number> | undefined;
	pending: { changes: ReadonlySet<number>; toggles: ReadonlySet<number> };
	selectedId: number | null;
	onSelect: (connection: LlmConnection) => void;
	onEdit: (connection: LlmConnection) => void;
	onToggleEnabled: (connection: LlmConnection, enabled: boolean) => void;
	onDelete: (connection: LlmConnection) => void;
	onAdd?: () => void;
	/** A new connection is being saved; Add waits for it, so a dismissed form cannot add it twice. */
	addDisabled?: boolean;
}

function hostOf(baseUrl: string): string {
	try {
		return new URL(baseUrl).host;
	} catch {
		return baseUrl;
	}
}

const SKELETON_COLUMNS = ["w-40", "w-24", { width: "w-6", numeric: true }, "w-9", null];

function ConnectionsTableHeader() {
	return (
		<TableHeader>
			<TableRow>
				<TableHead scope="col">Connection</TableHead>
				<TableHead scope="col">API</TableHead>
				<TableHead scope="col" numeric>
					Models
				</TableHead>
				<TableHead scope="col">Active</TableHead>
				<TableHead scope="col" className="text-end">
					Actions
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

/** Choose a connection to manage its models. You must remove its models before you can delete the connection. */
export function AdminLlmConnectionsTable({
	state,
	modelCounts,
	pending,
	selectedId,
	onSelect,
	onEdit,
	onToggleEnabled,
	onDelete,
	onAdd,
	addDisabled = false,
}: AdminLlmConnectionsTableProps) {
	const [deleting, setDeleting] = useState<LlmConnection | null>(null);
	const [turningOff, setTurningOff] = useState<LlmConnection | null>(null);
	const modelsOn = (connection: LlmConnection) => modelCounts?.[connection.id] ?? 0;
	// The server refuses to delete a connection that still has models.
	const keepsModels = (connection: LlmConnection) =>
		modelCounts !== undefined && modelsOn(connection) > 0;
	const keepsModelsId = useId();

	if (state.status === "error") {
		return (
			<QueryErrorAlert
				error={state.error}
				title="We could not load connections"
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}

	if (state.status === "loading") {
		return (
			<Table aria-busy bordered>
				<TableCaption className="sr-only">Provider connections on this instance</TableCaption>
				<ConnectionsTableHeader />
				<TableSkeleton columns={SKELETON_COLUMNS} rows={3} />
			</Table>
		);
	}

	const { connections } = state;
	if (connections.length === 0) {
		return (
			<EmptyState
				icon={<Plug aria-hidden />}
				title="No connections yet"
				description="Connect an AI provider to share models with workspaces."
				action={
					onAdd && (
						<Button disabled={addDisabled} onClick={onAdd}>
							<Plus className="size-4" aria-hidden />
							Add connection
						</Button>
					)
				}
			/>
		);
	}

	return (
		<div className="space-y-2">
			{connections.map((connection) => (
				<LlmKeyRefusedAlert key={connection.id} connection={connection} />
			))}
			<Table bordered>
				<TableCaption className="sr-only">Provider connections on this instance</TableCaption>
				<ConnectionsTableHeader />
				<CurrentList currentId={selectedId?.toString()} render={<TableBody />}>
					{connections.map((connection) => {
						const toggling = pending.toggles.has(connection.id);
						const busy = toggling || pending.changes.has(connection.id);
						return (
							<CurrentListItem
								key={connection.id}
								itemId={String(connection.id)}
								render={
									<TableRow variant={selectedId === connection.id ? "highlighted" : "default"} />
								}
							>
								<TableHead
									scope="row"
									variant="body"
									className="max-w-64 min-w-36 align-middle wrap-anywhere"
								>
									<div>{connection.displayName}</div>
									<div className="text-xs font-normal text-muted-foreground">
										{hostOf(connection.baseUrl)}
									</div>
								</TableHead>
								<TableCell>
									<Badge variant="secondary">
										{PROVIDER_PRESET_LABELS[presetForConnection(connection)]}
									</Badge>
								</TableCell>
								<TableCell numeric>
									{modelCounts === undefined ? "—" : modelsOn(connection)}
								</TableCell>
								<TableCell>
									<div className="flex items-center gap-2">
										<Switch
											checked={connection.enabled}
											pending={toggling}
											disabled={
												pending.changes.has(connection.id) ||
												(connection.enabled && modelCounts === undefined)
											}

											// Names the object, not the action: the switch already carries its state in
											// `aria-checked`, and a label that flips reads as part of that state.
											aria-label={connection.displayName}
											data-agent-confirm={`Turns ${connection.displayName} on or off for every workspace.`}
											// The switch shows the saved value, so it refuses the change and asks for it instead.
											onCheckedChange={(checked, details) => {
												details.cancel();
												const stopsWork = !checked && modelsOn(connection) > 0;
												if (stopsWork) {
													setTurningOff(connection);
												} else {
													onToggleEnabled(connection, checked);
												}
											}}
										/>
									</div>
								</TableCell>
								<TableCell className="text-end">
									<EditDeleteActions
										name={connection.displayName}
										disabled={busy}
										deleteBlockedBy={keepsModels(connection) ? keepsModelsId : undefined}
										onEdit={() => onEdit(connection)}
										onDelete={() => setDeleting(connection)}
									>
										<Button
											type="button"
											variant="outline"
											size="sm"
											disabled={busy}

											aria-label={`Manage models for ${connection.displayName}`}
											onClick={() => onSelect(connection)}
										>
											Manage models
										</Button>
									</EditDeleteActions>
								</TableCell>
							</CurrentListItem>
						);
					})}
				</CurrentList>
			</Table>
			{connections.some(keepsModels) && (
				<p id={keepsModelsId} className="text-xs text-muted-foreground">
					Delete the models on this connection first.
				</p>
			)}

			<ConfirmDialog
				subject={deleting}
				onClose={() => setDeleting(null)}
				title={(connection) => `Delete “${connection.displayName}”?`}
				description="Hephaestus will delete the saved credential. You cannot undo this."
				confirmLabel="Delete connection"
				onConfirm={onDelete}
			/>

			<ConfirmDialog
				subject={turningOff}
				onClose={() => setTurningOff(null)}
				title={(connection) => `Turn off “${connection.displayName}”?`}
				description={(connection) => (
					<>
						This immediately stops requests through{" "}
						{modelsOn(connection) === 1 ? "the model" : `all ${modelsOn(connection)} models`} on
						this connection. Practice reviews and conversations cannot run on them until you turn
						the connection back on, or until each workspace picks another model.
					</>
				)}
				confirmLabel="Turn off connection"
				cancelLabel="Keep active"
				onConfirm={(connection) => onToggleEnabled(connection, false)}
			/>
		</div>
	);
}
