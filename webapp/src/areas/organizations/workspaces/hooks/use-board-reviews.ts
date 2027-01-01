import { useQuery } from "@tanstack/react-query";
import { getWorkspaceOptions } from "@/api/@tanstack/react-query.gen";
import type { WorkspaceSettingsPageProps } from "@/areas/organizations/workspaces/admin/settings/WorkspaceSettingsPage";
import { useUpdateWorkspaceFeatures } from "@/areas/organizations/workspaces/hooks/use-update-workspace-features";
import { panelState } from "@/lib/panel-state";

export function useBoardReviews(
	routeSlug: string,
	workspaceSlug: string | undefined,
): WorkspaceSettingsPageProps["boardReviews"] {
	const workspaceDetails = useQuery(getWorkspaceOptions({ path: { workspaceSlug: routeSlug } }));
	const saveBoardReviews = useUpdateWorkspaceFeatures(routeSlug, {
		success: "Board reviews setting saved.",
		error: "We could not save the board reviews setting.",
	});
	if (workspaceSlug === undefined) {
		return { status: "loading" };
	}
	return panelState(workspaceDetails, ({ boardReviewsEnabled }) => ({
		status: "ready" as const,
		enabled: boardReviewsEnabled,
		pending: saveBoardReviews.isPending,
		onChange: (enabled) =>
			saveBoardReviews.mutate({
				path: { workspaceSlug },
				body: { boardReviewsEnabled: enabled },
			}),
	}));
}
