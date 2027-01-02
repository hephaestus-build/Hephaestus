import { useQueryClient } from "@tanstack/react-query";
import type { ComponentProps } from "react";
import { ConnectionReviews } from "@/areas/context/connections/admin/integrations/ConnectionReviews";
import { workspaceSetup } from "@/areas/context/connections/hooks/setup-cache";
import { syncPollInterval } from "@/areas/context/connections/lib/sync-poll";
import { useLastChangeReview } from "@/areas/reviews/runs/use-last-change-review";
import { useUpdateWorkspaceFeatures } from "@/modules/organizations/workspaces/use-update-workspace-features";

import { ConversationSetup } from "./-ConversationSetup";

export function ReviewSetup({
	workspaceSlug,
	connectionId,
	source,
	reading,
	reviewsEnabled,
}: Pick<ComponentProps<typeof ConnectionReviews>, "source" | "reading"> & {
	workspaceSlug: string;
	connectionId: number;
	reviewsEnabled: boolean;
}) {
	const client = useQueryClient();
	const { latest, readAgain } = useLastChangeReview(workspaceSlug, connectionId, syncPollInterval);
	const features = useUpdateWorkspaceFeatures(workspaceSlug, {
		success: "Reviews are on in this workspace",
		error: "We could not turn on Reviews",
	});
	return (
		<>
			<ConnectionReviews
				source={source}
				reading={reading}
				reviewsEnabled={reviewsEnabled}
				turningOn={features.isPending}
				onTurnOn={() =>
					features.mutate(
						{ path: { workspaceSlug }, body: { practicesEnabled: true } },
						{
							onSettled: () => {
								readAgain();
								void client.invalidateQueries({
									queryKey: workspaceSetup(workspaceSlug).queryKey,
								});
							},
						},
					)
				}
				latest={latest}
			/>
			<ConversationSetup
				workspaceSlug={workspaceSlug}
				connectionId={connectionId}
				integration={source}
			/>
		</>
	);
}
