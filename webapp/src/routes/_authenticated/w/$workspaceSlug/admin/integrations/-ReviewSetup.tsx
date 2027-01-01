import { useQuery, useQueryClient } from "@tanstack/react-query";
import type { ComponentProps } from "react";
import {
	getLastChangeReviewOptions,
	getWorkspaceSetupQueryKey,
} from "@/api/@tanstack/react-query.gen";
import { ConnectionReviews } from "@/areas/context/connections/admin/integrations/ConnectionReviews";
import { syncPollInterval } from "@/areas/context/connections/lib/sync-poll";
import { useUpdateWorkspaceFeatures } from "@/areas/organizations/workspaces/hooks/use-update-workspace-features";
import { panelState } from "@/lib/panel-state";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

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
	const latestOptions = getLastChangeReviewOptions({ path: { workspaceSlug, connectionId } });
	const latest = useQuery({
		...latestOptions,
		select: ({ change }) => {
			if (!change) {
				return change;
			}
			return {
				title: change.title,
				url: change.url,
				seenAt: change.seenAt,
				status: change.status,
				explanation: change.explanation?.text,
			};
		},
		refetchOnMount: "always",
		refetchInterval: ({ state }) => {
			if (state.status === "error") {
				return false;
			}
			const change = state.data?.change;
			return syncPollInterval(
				change?.status === "QUEUED" || change?.status === "RUNNING" || change?.reason === "WAITING",
			);
		},
	});
	useQueryReadRefusal(latestOptions.queryKey, latest.isError, latest.error);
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
								void client.invalidateQueries({ queryKey: latestOptions.queryKey });
								void client.invalidateQueries({
									queryKey: getWorkspaceSetupQueryKey({ path: { workspaceSlug } }),
								});
							},
						},
					)
				}
				latest={panelState(latest, (change) =>
					latest.isFetchedAfterMount
						? { status: "ready" as const, change }
						: { status: "loading" as const },
				)}
			/>
			<ConversationSetup
				workspaceSlug={workspaceSlug}
				connectionId={connectionId}
				integration={source}
			/>
		</>
	);
}
