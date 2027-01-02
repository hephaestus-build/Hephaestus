import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";
import { useAvailableModels } from "@/areas/ai/budgets/hooks/use-available-models";
import { ModelAssignmentsPage } from "@/areas/ai/models/admin/workspace-llm/ModelAssignmentsPage";
import { WorkspaceLlmConnectionFormDialog } from "@/areas/ai/models/admin/workspace-llm/WorkspaceLlmConnectionFormDialog";
import { WorkspaceLlmModelFormDialog } from "@/areas/ai/models/admin/workspace-llm/WorkspaceLlmModelFormDialog";
import { WorkspaceLlmProviderPanel } from "@/areas/ai/models/admin/workspace-llm/WorkspaceLlmProviderPanel";
import { useModelAssignments } from "@/areas/ai/models/hooks/use-model-assignments";
import {
	useWorkspaceProviders,
	type WorkspaceProvidersProps,
} from "@/areas/ai/models/hooks/use-workspace-providers";
import { ModelBudgetNotices } from "@/areas/ai/usage/admin/ModelBudgetNotices";
import { useModelBudget } from "@/areas/ai/usage/hooks/use-model-budget";
import { MODEL_PURPOSES } from "@/areas/ai/vocabulary/model-purpose-defs";
import { useRefreshOnboarding } from "@/areas/organizations/membership/hooks/use-refresh-onboarding";
import { useModelWorkspace } from "@/areas/organizations/workspaces/hooks/use-model-workspace";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";

const modelsSearchSchema = z.object({
	purpose: z.enum(MODEL_PURPOSES).optional().catch(undefined),
});

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/models")({
	head: workspaceAdminHead(PAGE_LABELS["workspace-ai-models"]),
	validateSearch: modelsSearchSchema,
	remountDeps: ({ params }) => params.workspaceSlug,
	component: ModelsContainer,
});

function ModelsContainer() {
	const { workspaceSlug } = Route.useParams();
	const { purpose: focusPurpose } = Route.useSearch();
	const setSearch = useSearchState();
	const workspaceQuery = useModelWorkspace(workspaceSlug);
	const availableModelsQuery = useAvailableModels(workspaceSlug);
	const refreshOnboarding = useRefreshOnboarding(workspaceSlug);
	const { page, providerProps } = useModelAssignments({
		workspaceSlug,
		workspaceQuery,
		availableModelsQuery,
		refreshOnboarding,
	});
	const usage = useModelBudget(workspaceSlug);
	return (
		<ModelAssignmentsPage
			{...page}
			focusPurpose={focusPurpose}
			onFocusPurposeClosed={() => {
				void setSearch((previous) => ({ ...previous, purpose: undefined }), { replace: true });
			}}
			budgetNotices={usage && <ModelBudgetNotices workspaceSlug={workspaceSlug} usage={usage} />}
			providerPanel={<WorkspaceProviders {...providerProps} />}
		/>
	);
}
function WorkspaceProviders(providerProps: WorkspaceProvidersProps) {
	const providers = useWorkspaceProviders(providerProps);
	const { failure } = providers;
	const refreshNotice =
		failure === undefined ? undefined : (
			<QueryErrorAlert
				error={failure.error}
				title="We could not refresh your AI providers"
				pending={failure.pending}
				onRetry={failure.onRetry}
			/>
		);
	return (
		<>
			<WorkspaceLlmProviderPanel {...providers.panel} />
			<WorkspaceLlmConnectionFormDialog {...providers.connectionForm} notice={refreshNotice} />
			<WorkspaceLlmModelFormDialog {...providers.modelForm} notice={refreshNotice} />
			<ConfirmAccessDialog {...providers.confirmation} />
		</>
	);
}
