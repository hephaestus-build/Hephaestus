import { useQuery } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { Plus } from "lucide-react";
import { lazy } from "react";
import { LoadOnOpen } from "@/components/patterns/content/LoadOnOpen";
import { DocLink } from "@/components/patterns/details/DocLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { InstanceNewWorkspaceBudgetCard } from "@/modules/ai/budgets/InstanceNewWorkspaceBudgetCard";
import { InstanceNewWorkspaceBudgetDialog } from "@/modules/ai/budgets/InstanceNewWorkspaceBudgetDialog";
import { useInstanceModels } from "@/modules/ai/budgets/use-instance-models";
import { useNewWorkspaceBudget } from "@/modules/ai/budgets/use-new-workspace-budget";
import { AdminLlmModelAccessDialog } from "@/modules/ai/models/AdminLlmModelAccessDialog";
import { AdminLlmModelFormDialog } from "@/modules/ai/models/AdminLlmModelFormDialog";
import { AdminLlmModelsSection } from "@/modules/ai/models/AdminLlmModelsSection";
import { AdminLlmConnectionFormDialog } from "@/modules/ai/providers/AdminLlmConnectionFormDialog";
import { AdminLlmConnectionsTable } from "@/modules/ai/providers/AdminLlmConnectionsTable";
import { InstanceLlmSettingsCard } from "@/modules/ai/providers/InstanceLlmSettingsCard";
import { allWorkspacesOptions } from "@/modules/organizations/workspaces/workspace-cache";
import { instanceAdminHead } from "@/modules/platform/navigation/shared/page-title";

const AdminLlmModelCacheRatesDialog = lazy(async () => {
	const { AdminLlmModelCacheRatesDialog: Dialog } =
		await import("@/modules/ai/models/AdminLlmModelCacheRatesDialog");
	return { default: Dialog };
});

export const Route = createFileRoute("/_authenticated/admin/models")({
	head: instanceAdminHead(PAGE_LABELS["instance-ai-models"]),
	component: AdminLlmPage,
});

function AdminLlmPage() {
	const workspaces = useQuery(allWorkspacesOptions());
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
			<RecentSignInContainer {...page.signInRequest} />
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
