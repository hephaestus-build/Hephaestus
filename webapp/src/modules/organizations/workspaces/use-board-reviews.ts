import { useQuery } from "@tanstack/react-query";
import { panelState } from "@/lib/panel-state";
import { useUpdateWorkspaceFeatures } from "@/modules/organizations/workspaces/use-update-workspace-features";
import { workspaceDetailsOptions } from "@/modules/organizations/workspaces/workspace-cache";
import type { WorkspaceSettingsPageProps } from "@/modules/organizations/workspaces/WorkspaceSettingsPage";

export function useBoardReviews(
	routeSlug: string,
	workspaceSlug: string | undefined,
): WorkspaceSettingsPageProps["boardReviews"] {
	const workspaceDetails = useQuery(workspaceDetailsOptions(routeSlug));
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
