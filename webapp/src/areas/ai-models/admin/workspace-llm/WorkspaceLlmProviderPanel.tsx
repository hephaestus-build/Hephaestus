import { CircleAlert, Plug, Plus } from "lucide-react";
import { useId, useState } from "react";
import { LoadingRegion } from "@/components/ui/loading-region";
import type { RefreshFailure } from "@/runtime/tanstack-query/infinite-list";

import type {
	WorkspaceLlmConnection,
	WorkspaceLlmModel,
	WorkspaceLlmProbeResult,
} from "@/api/types.gen";
import { LlmConnectionApi } from "@/areas/ai-models/admin/llm/LlmConnectionApi";
import { apiKeyLine } from "@/areas/ai-models/admin/llm/LlmConnectionFields";
import { LlmKeyRefusedAlert } from "@/areas/ai-models/admin/llm/LlmKeyRefusedAlert";
import { MODEL_READINESS_DEFS } from "@/areas/ai-models/vocabulary/model-readiness-defs";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Alert, AlertDescription, AlertRegion, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

import { WorkspaceLlmModelsTable } from "./WorkspaceLlmModelsTable";

export type ProviderTestResult =
	| { status: "answered"; result: WorkspaceLlmProbeResult }
	| { status: "failed"; message: string };

export type ProviderPanelState = PanelState<{
	connections: WorkspaceLlmConnection[];
	models: WorkspaceLlmModel[];
	refreshFailure?: RefreshFailure;
}>;

export interface WorkspaceLlmProviderPanelProps {
	state: ProviderPanelState;
	/**
	 * Whether this workspace may register *new* providers and models now. False does not hide the
	 * panel: providers already connected stay listed and editable.
	 */
	registrationAllowed: boolean;
	testResults: ReadonlyMap<number, ProviderTestResult>;
	testingConnectionIds: ReadonlySet<number>;
	writingConnectionIds: ReadonlySet<number>;
	writingModelIds: ReadonlySet<number>;
	/** A new provider is being saved; Add waits for it, so a dismissed form cannot add it twice. */
	addingConnection?: boolean;
	/** Providers with a new model being saved; their Add model waits for it. */
	addingModelConnectionIds?: ReadonlySet<number>;
	onAddConnection: () => void;
	onEditConnection: (connection: WorkspaceLlmConnection) => void;
	onTestConnection: (connection: WorkspaceLlmConnection) => void;
	onDisconnect: (connection: WorkspaceLlmConnection) => void;
	onAddModel: (connection: WorkspaceLlmConnection) => void;
	onEditModel: (model: WorkspaceLlmModel) => void;
	onDeleteModel: (model: WorkspaceLlmModel) => void;
}

interface TestOutcome {
	tone: "ok" | "failed";
	message: string;
}

function testOutcome(test: ProviderTestResult): TestOutcome {
	if (test.status === "failed") {
		return { tone: "failed", message: test.message };
	}
	const { result } = test;
	if (result.reachable) {
		const count = result.modelCount;
		return { tone: "ok", message: `Connected. ${count} model${count === 1 ? "" : "s"} available.` };
	}
	return { tone: "failed", message: result.message ?? "We could not reach the provider." };
}

const NO_IDS: ReadonlySet<number> = new Set();

const TITLE = "Your providers";
const DESCRIPTION = "When you use your own API key, the provider bills the account that owns it.";

function ProviderPanelSkeleton() {
	return (
		<LoadingRegion label="Loading providers…">
			<div className="space-y-3">
				<div className="space-y-1.5">
					<Skeleton className="h-5 w-48" />
					<Skeleton className="h-4 w-64" />
				</div>
				<Skeleton className="h-24 w-full" />
			</div>
		</LoadingRegion>
	);
}

export function WorkspaceLlmProviderPanel({
	state,
	registrationAllowed,
	testResults,
	testingConnectionIds,
	writingConnectionIds,
	writingModelIds,
	addingConnection = false,
	addingModelConnectionIds = NO_IDS,
	onAddConnection,
	onEditConnection,
	onTestConnection,
	onDisconnect,
	onAddModel,
	onEditModel,
	onDeleteModel,
}: WorkspaceLlmProviderPanelProps) {
	const [disconnecting, setDisconnecting] = useState<WorkspaceLlmConnection | null>(null);
	if (state.status === "error" && disconnecting !== null) {
		setDisconnecting(null);
	}
	const connections = state.status === "ready" ? state.connections : [];
	const refreshFailure = state.status === "ready" ? state.refreshFailure : undefined;
	const failure = state.status === "error" ? state : refreshFailure;

	return (
		<Section
			title={TITLE}
			description={DESCRIPTION}
			className="space-y-6"
			actions={
				registrationAllowed && connections.length > 0 ? (
					<Button size="sm" variant="outline" disabled={addingConnection} onClick={onAddConnection}>
						<Plus className="size-4" aria-hidden /> Add provider
					</Button>
				) : undefined
			}
		>
			{state.status === "loading" && <ProviderPanelSkeleton />}
			{state.status !== "loading" && (
				<div className="space-y-8">
					{failure !== undefined && (
						<QueryErrorAlert
							error={failure.error}
							title={
								state.status === "error"
									? "We could not load your AI providers"
									: "We could not refresh your AI providers"
							}
							pending={failure.pending}
							onRetry={failure.onRetry}
						/>
					)}
					{state.status === "ready" && !registrationAllowed && (
						<Alert>
							<CircleAlert aria-hidden />
							<AlertTitle>New workspace providers and models are disabled</AlertTitle>
							<AlertDescription>
								Ask an instance admin to allow new providers and models.
								{connections.length > 0 &&
									" You can still use and edit existing providers and models."}
							</AlertDescription>
						</Alert>
					)}
					{state.status === "ready" &&
						(connections.length === 0 ? (
							<EmptyState
								icon={<Plug />}
								title={registrationAllowed ? "Connect your own provider" : "No workspace providers"}
								description="Hephaestus encrypts your API key and uses it only for this workspace."
								action={
									registrationAllowed && (
										<Button disabled={addingConnection} onClick={onAddConnection}>
											<Plus className="size-4" aria-hidden /> Add provider
										</Button>
									)
								}
							/>
						) : (
							connections.map((connection) => (
								<ProviderSection
									key={connection.id}
									connection={connection}
									models={state.models.filter((model) => model.connectionId === connection.id)}
									registrationAllowed={registrationAllowed}
									test={testResults.get(connection.id)}
									testing={testingConnectionIds.has(connection.id)}
									writing={writingConnectionIds.has(connection.id)}
									writingModelIds={writingModelIds}
									addingModel={addingModelConnectionIds.has(connection.id)}
									onEdit={() => onEditConnection(connection)}
									onTest={() => onTestConnection(connection)}
									onDisconnect={() => setDisconnecting(connection)}
									onAddModel={() => onAddModel(connection)}
									onEditModel={onEditModel}
									onDeleteModel={onDeleteModel}
								/>
							))
						))}
				</div>
			)}

			<ConfirmDialog
				subject={disconnecting}
				onClose={() => setDisconnecting(null)}
				title={(connection) => `Disconnect “${connection.displayName}”?`}
				description="The stored credential will be permanently removed. You cannot undo this."
				confirmLabel="Disconnect provider"
				onConfirm={onDisconnect}
			/>
		</Section>
	);
}

interface ProviderSectionProps {
	connection: WorkspaceLlmConnection;
	models: WorkspaceLlmModel[];
	registrationAllowed: boolean;
	test: ProviderTestResult | undefined;
	testing: boolean;
	writing: boolean;
	writingModelIds: ReadonlySet<number>;
	addingModel: boolean;
	onEdit: () => void;
	onTest: () => void;
	onDisconnect: () => void;
	onAddModel: () => void;
	onEditModel: (model: WorkspaceLlmModel) => void;
	onDeleteModel: (model: WorkspaceLlmModel) => void;
}

function ProviderSection({
	connection,
	models,
	registrationAllowed,
	test,
	testing,
	writing,
	writingModelIds,
	addingModel,
	onEdit,
	onTest,
	onDisconnect,
	onAddModel,
	onEditModel,
	onDeleteModel,
}: ProviderSectionProps) {
	const outcome = test && testOutcome(test);
	const keepsModels = models.length > 0;
	const keepsModelsId = useId();
	return (
		<Section
			level={3}
			size="sm"
			title={connection.displayName}
			description={
				<span className="flex flex-wrap items-center gap-x-4 gap-y-1">
					<LlmConnectionApi connection={connection} />
					<span>{apiKeyLine(connection)}</span>
				</span>
			}
			// Accessible action names must identify the provider and begin with the visible button label (WCAG 2.4.6, 2.5.3).
			actions={
				<div className="flex flex-col gap-1 sm:items-end">
					<div className="flex flex-wrap items-center gap-2">
						{!connection.enabled && <StatusBadge def={MODEL_READINESS_DEFS.OFF} />}
						<Button
							variant="outline"
							size="sm"
							aria-label={`Edit ${connection.displayName}`}
							disabled={writing}
							onClick={onEdit}
						>
							Edit
						</Button>
						<Button
							variant="outline"
							size="sm"
							aria-label={
								testing
									? `Testing… ${connection.displayName}`
									: `Test connection to ${connection.displayName}`
							}
							disabled={testing || writing}
							onClick={onTest}
						>
							{testing ? "Testing…" : "Test connection"}
						</Button>
						<Button
							variant="destructive-outline"
							size="sm"
							aria-label={`Disconnect ${connection.displayName}`}
							aria-describedby={keepsModels ? keepsModelsId : undefined}
							disabled={writing || keepsModels}
							onClick={onDisconnect}
						>
							Disconnect
						</Button>
						{registrationAllowed && (
							<Button
								variant="outline"
								size="sm"
								aria-label={`Add model to ${connection.displayName}`}
								disabled={addingModel}
								onClick={onAddModel}
							>
								<Plus className="size-4" aria-hidden /> Add model
							</Button>
						)}
					</div>
					{keepsModels && (
						<p id={keepsModelsId} className="text-xs text-muted-foreground">
							To disconnect, delete its models first.
						</p>
					)}
				</div>
			}
		>
			<LlmKeyRefusedAlert connection={connection} />
			{/* Mounted empty, so a result is announced when it arrives (ARIA22). Polite: an assertive
			    one would cut across whatever is being read (SC 4.1.3). */}
			<AlertRegion>
				{outcome?.tone === "ok" && (
					<Alert variant="success">
						<AlertDescription>{outcome.message}</AlertDescription>
					</Alert>
				)}
			</AlertRegion>
			{/* A failure still earns an assertive alert. */}
			{outcome?.tone === "failed" && (
				<Alert variant="destructive">
					<AlertDescription>{outcome.message}</AlertDescription>
				</Alert>
			)}
			<WorkspaceLlmModelsTable
				providerName={connection.displayName}
				apiProtocol={connection.apiProtocol}
				models={models}
				mutatingIds={writingModelIds}
				onEdit={onEditModel}
				onDelete={onDeleteModel}
			/>
		</Section>
	);
}
