import { useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { z } from "zod";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { useSearchState } from "@/lib/search-params";
import { RecentSignInContainer } from "@/modules/accounts/signin/RecentSignInContainer";
import { ModelBudgetNotices } from "@/modules/ai/budgets/ModelBudgetNotices";
import { useAvailableModels } from "@/modules/ai/budgets/use-available-models";
import { useModelBudget } from "@/modules/ai/budgets/use-model-budget";
import {
	useWorkspaceProviders,
	type WorkspaceProvidersProps,
} from "@/modules/ai/budgets/use-workspace-providers";
import { MODEL_PURPOSES } from "@/modules/ai/models/assignments/model-purpose-defs";
import { ModelAssignmentsPage } from "@/modules/ai/models/assignments/ModelAssignmentsPage";
import { useModelAssignments } from "@/modules/ai/models/assignments/use-model-assignments";
import { WorkspaceLlmModelFormDialog } from "@/modules/ai/models/WorkspaceLlmModelFormDialog";
import { WorkspaceLlmProviderPanel } from "@/modules/ai/models/WorkspaceLlmProviderPanel";
import { WorkspaceLlmConnectionFormDialog } from "@/modules/ai/providers/WorkspaceLlmConnectionFormDialog";
import { memberSetupOptions } from "@/modules/organizations/membership/member-setup-cache";
import { useWorkspaceDetails } from "@/modules/organizations/workspaces/use-workspace-details";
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
	const queryClient = useQueryClient();
	const { query: workspaceQuery } = useWorkspaceDetails(workspaceSlug);
	const availableModelsQuery = useAvailableModels(workspaceSlug);
	const { page, providerProps } = useModelAssignments({
		workspaceSlug,
		workspaceQuery,
		availableModelsQuery,
		refreshOnboarding: async () =>
			queryClient.invalidateQueries({ queryKey: memberSetupOptions(workspaceSlug).queryKey }),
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
			<RecentSignInContainer {...providers.signInRequest} />
		</>
	);
}
