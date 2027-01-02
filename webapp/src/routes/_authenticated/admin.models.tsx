import { createFileRoute } from "@tanstack/react-router";
import { Plus } from "lucide-react";
import { lazy } from "react";
import { useNewWorkspaceBudget } from "@/areas/ai/budgets/hooks/use-new-workspace-budget";
import { InstanceNewWorkspaceBudgetCard } from "@/areas/ai/budgets/InstanceNewWorkspaceBudgetCard";
import { InstanceNewWorkspaceBudgetDialog } from "@/areas/ai/budgets/InstanceNewWorkspaceBudgetDialog";
import { AdminLlmConnectionFormDialog } from "@/areas/ai/models/admin/instance-llm/AdminLlmConnectionFormDialog";
import { AdminLlmConnectionsTable } from "@/areas/ai/models/admin/instance-llm/AdminLlmConnectionsTable";
import { AdminLlmModelAccessDialog } from "@/areas/ai/models/admin/instance-llm/AdminLlmModelAccessDialog";
import { AdminLlmModelFormDialog } from "@/areas/ai/models/admin/instance-llm/AdminLlmModelFormDialog";
import { AdminLlmModelsSection } from "@/areas/ai/models/admin/instance-llm/AdminLlmModelsSection";
import { InstanceLlmSettingsCard } from "@/areas/ai/models/admin/instance-llm/InstanceLlmSettingsCard";
import { useInstanceModels } from "@/areas/ai/models/hooks/use-instance-models";
import { useModelWorkspaces } from "@/areas/organizations/workspaces/hooks/use-model-workspaces";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { LoadOnOpen } from "@/components/patterns/content/LoadOnOpen";
import { DocLink } from "@/components/patterns/details/DocLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { instanceAdminHead } from "@/modules/platform/navigation/shared/page-title";

const AdminLlmModelCacheRatesDialog = lazy(async () => {
	const { AdminLlmModelCacheRatesDialog: Dialog } =
		await import("@/areas/ai/models/admin/instance-llm/AdminLlmModelCacheRatesDialog");
	return { default: Dialog };
});

export const Route = createFileRoute("/_authenticated/admin/models")({
	head: instanceAdminHead(PAGE_LABELS["instance-ai-models"]),
	component: AdminLlmPage,
});

function AdminLlmPage() {
	const workspaces = useModelWorkspaces();
	const page = useInstanceModels(workspaces);
	return (
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["instance-ai-models"]}
				description={
					<>
						Connect a provider, add a model and its price, then activate the provider and model.
						Workspace admins can assign shared models to specific tasks.{" "}
						<DocLink doc="modelSetup">Set up a model step by step</DocLink>.
					</>
				}
				actions={
					<Button
						disabled={!page.connectionsReady || page.connectionsTable.addDisabled}
						onClick={page.connectionsTable.onAdd}
					>
						<Plus className="size-4" aria-hidden />
						Add provider
					</Button>
				}
			/>

			<AdminLlmConnectionsTable {...page.connectionsTable} />
			{page.modelsFailure && (
				<QueryErrorAlert title="We could not load models" {...page.modelsFailure} />
			)}
			{page.models && <AdminLlmModelsSection {...page.models} />}
			{page.settingsFailure && (
				<QueryErrorAlert title="We could not load AI settings" {...page.settingsFailure} />
			)}
			{page.settings && <InstanceLlmSettingsCard {...page.settings} />}
			<NewWorkspaceBudgetSection />
			<AdminLlmConnectionFormDialog {...page.connectionForm} />
			<AdminLlmModelFormDialog {...page.modelForm} />
			<AdminLlmModelAccessDialog {...page.access} />
			<LoadOnOpen open={page.cacheRates.open}>
				<AdminLlmModelCacheRatesDialog {...page.cacheRates} />
			</LoadOnOpen>
			<ConfirmAccessDialog {...page.confirmation} />
		</PageLayout>
	);
}

function NewWorkspaceBudgetSection() {
	const { state, dialog } = useNewWorkspaceBudget();
	return (
		<>
			<InstanceNewWorkspaceBudgetCard state={state} />
			<InstanceNewWorkspaceBudgetDialog {...dialog} />
		</>
	);
}
