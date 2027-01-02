import { useQueryClient } from "@tanstack/react-query";
import type { ComponentProps } from "react";
import { ConnectionReviews } from "@/modules/context/connections/ConnectionReviews";
import { workspaceSetup } from "@/modules/context/queries/setup/setup-cache";
import { syncPollInterval } from "@/modules/context/sync/sync-poll";
import { useUpdateWorkspaceFeatures } from "@/modules/organizations/workspaces/use-update-workspace-features";
import { useLastChangeReview } from "@/modules/reviews/history/use-last-change-review";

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
