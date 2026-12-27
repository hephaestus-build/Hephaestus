import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { acceptPracticeRelease, declinePracticeRelease } from "@/api/sdk.gen";
import type { ReleaseDecision } from "@/areas/practices/admin/practices/PracticeReleaseReview";
import { toast } from "@/lib/toast";

import {
	getPracticeQueryKey,
	listPracticeReleasesOptions,
	listPracticeReleasesQueryKey,
	listPracticesQueryKey,
	listPracticeVersionsQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { WorkspaceCatalogUpdatesPage } from "@/areas/practices/admin/practices/WorkspaceCatalogUpdatesPage";
import { refreshPracticeGuidance } from "@/areas/practices/hooks/practice-guidance-cache";
import { workspaceAdminHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/releases")({
	remountDeps: ({ params }) => params.workspaceSlug,
	head: workspaceAdminHead("Catalog updates"),
	component: CatalogUpdatesRoute,
});

function CatalogUpdatesRoute() {
	const { workspaceSlug } = Route.useParams();
	const queryClient = useQueryClient();
	const query = useQuery(listPracticeReleasesOptions({ path: { workspaceSlug } }));
	const refresh = async (practiceSlug: string) => {
		const path = { workspaceSlug, practiceSlug };
		await Promise.all([
			queryClient.invalidateQueries({ queryKey: getPracticeQueryKey({ path }) }),
			queryClient.invalidateQueries({ queryKey: listPracticeVersionsQueryKey({ path }) }),
			queryClient.invalidateQueries({
				queryKey: listPracticeReleasesQueryKey({ path: { workspaceSlug } }),
			}),
			queryClient.invalidateQueries({
				queryKey: listPracticesQueryKey({ path: { workspaceSlug } }),
			}),
		]);
	};
	const decision = useMutation({
		mutationFn: async (change: ReleaseDecision) => {
			const path = { workspaceSlug, slug: change.practiceSlug };
			const headers = { "If-Match": `"${change.etag}"` };
			if (change.action === "accept") {
				await acceptPracticeRelease({
					path,
					headers,
					body: { choices: change.choices },
					throwOnError: true,
				});
			} else {
				await declinePracticeRelease({ path, headers, throwOnError: true });
			}
		},
		onSuccess: async (_data, { action, practiceSlug }) => {
			await Promise.all([
				refresh(practiceSlug),
				action === "accept" && refreshPracticeGuidance(queryClient, workspaceSlug, practiceSlug),
			]);
			toast.success(action === "accept" ? "Practice update accepted" : "Practice update declined");
		},
		onError: (error, { action, practiceSlug }) => {
			if (problemStatusOf(error) === 412) {
				void refresh(practiceSlug);
			}
			toast.error(`We could not ${action} the update`, { description: problemDetailOf(error) });
		},
	});
	return (
		<WorkspaceCatalogUpdatesPage
			workspaceSlug={workspaceSlug}
			state={panelState(query, (proposals) => ({ status: "ready" as const, proposals }))}
			pending={decision.isPending ? decision.variables : null}
			onDecide={decision.mutate}
		/>
	);
}
