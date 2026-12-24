import { Pencil, Plug, Plus, Trash2 } from "lucide-react";
import { useId, useState } from "react";

import type { LlmConnection } from "@/api/types.gen";
import { LlmKeyRefusedAlert } from "@/areas/ai-models/admin/llm/LlmKeyRefusedAlert";
import {
	PROVIDER_PRESET_LABELS,
	presetForConnection,
} from "@/areas/ai-models/lib/llm-provider-type";
import { ConfirmDialog } from "@/components/common/ConfirmDialog";
import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { TableRowsSkeleton } from "@/components/common/TableRowsSkeleton";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { Switch } from "@/components/ui/switch";
import {
	Table,
	TableBody,
	TableCaption,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";

export interface AdminLlmConnectionsTableProps {
	connections: LlmConnection[];
	modelCounts: Record<number, number>;
	/** False while the model catalog is unavailable: counts read `—` and a connection cannot be turned
	 * off, because that confirm has to count the models it stops. */
	modelCountsAvailable?: boolean;
	loading: boolean;
	isError: boolean;
	error?: unknown;
	onRetry?: () => void;
	pending: boolean;
	mutatingIds: ReadonlySet<number>;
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

const SKELETON_COLUMNS = ["w-40", "w-24", "w-6", "w-9", null];

function ConnectionsTableHeader() {
	return (
		<TableHeader>
			<TableRow>
				<TableHead scope="col">Connection</TableHead>
				<TableHead scope="col">API</TableHead>
				<TableHead scope="col">Models</TableHead>
				<TableHead scope="col">Active</TableHead>
				<TableHead scope="col" className="text-right">
					Actions
				</TableHead>
			</TableRow>
		</TableHeader>
	);
}

export function AdminLlmConnectionsTable({
	connections,
	modelCounts,
	modelCountsAvailable = true,
	loading,
	isError,
	error,
	onRetry,
	pending,
	mutatingIds,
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
	const modelsOn = (connection: LlmConnection) => modelCounts[connection.id] ?? 0;
	// The server refuses to delete a connection that still has models.
	const keepsModels = (connection: LlmConnection) =>
		modelCountsAvailable && modelsOn(connection) > 0;
	const keepsModelsId = useId();

	if (isError) {
		return (
			<QueryErrorAlert
				error={error}
				title="We could not load connections"
				pending={pending}
				onRetry={onRetry}
			/>
		);
	}

	if (loading) {
		return (
			<Table bordered>
				<TableCaption className="sr-only">Provider connections on this instance</TableCaption>
				<ConnectionsTableHeader />
				<TableRowsSkeleton columns={SKELETON_COLUMNS} rows={3} />
			</Table>
		);
	}

	if (connections.length === 0) {
		return (
			<Empty variant="outlined">
				<EmptyHeader>
					<EmptyMedia variant="icon">
						<Plug aria-hidden />
					</EmptyMedia>
					<EmptyTitle>No connections yet</EmptyTitle>
					<EmptyDescription>Add a provider connection to start sharing models.</EmptyDescription>
				</EmptyHeader>
				{onAdd && (
					<EmptyContent>
						<Button disabled={addDisabled} onClick={onAdd}>
							<Plus className="size-4" aria-hidden />
							Add connection
						</Button>
					</EmptyContent>
				)}
			</Empty>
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
				<TableBody>
					{connections.map((connection) => {
						const busy = mutatingIds.has(connection.id);
						return (
							<TableRow
								key={connection.id}
								data-state={selectedId === connection.id ? "selected" : undefined}
							>
								<TableCell>
									<div className="font-medium">{connection.displayName}</div>
									<div className="text-xs text-muted-foreground">{hostOf(connection.baseUrl)}</div>
								</TableCell>
								<TableCell>
									<Badge variant="secondary">
										{PROVIDER_PRESET_LABELS[presetForConnection(connection)]}
									</Badge>
								</TableCell>
								<TableCell numeric>
									{modelCountsAvailable ? (modelCounts[connection.id] ?? 0) : "—"}
								</TableCell>
								<TableCell>
									<div className="flex items-center gap-2">
										<Switch
											checked={connection.enabled}
											pending={busy}
											disabled={connection.enabled && !modelCountsAvailable}
											aria-busy={busy}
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
								<TableCell className="text-right">
									<div className="flex justify-end gap-1">
										<Button
											type="button"
											variant="outline"
											size="sm"
											disabled={busy}
											// No `aria-controls`: the route swaps that region between a spinner, an error
											// alert and the models section, so the IDREF dangles unless the models are up.
											aria-expanded={selectedId === connection.id}
											aria-label={`Manage models for ${connection.displayName}`}
											onClick={() => onSelect(connection)}
										>
											Manage models
										</Button>
										<Button
											type="button"
											variant="ghost"
											size="icon"
											aria-label={`Edit ${connection.displayName}`}
											disabled={busy}
											onClick={() => onEdit(connection)}
										>
											<Pencil className="size-4" aria-hidden />
										</Button>
										<Button
											type="button"
											variant="ghost"
											size="icon"
											aria-label={`Delete ${connection.displayName}`}
											aria-describedby={keepsModels(connection) ? keepsModelsId : undefined}
											disabled={busy || keepsModels(connection)}
											onClick={() => setDeleting(connection)}
										>
											<Trash2 className="size-4 text-destructive" aria-hidden />
										</Button>
									</div>
								</TableCell>
							</TableRow>
						);
					})}
				</TableBody>
			</Table>
			{connections.some(keepsModels) && (
				<p id={keepsModelsId} className="text-xs text-muted-foreground">
					To delete a connection, delete its models first.
				</p>
			)}

			<ConfirmDialog
				subject={deleting}
				onClose={() => setDeleting(null)}
				title={(connection) => `Delete “${connection.displayName}”?`}
				description="The stored credential will be permanently removed. You cannot undo this."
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
