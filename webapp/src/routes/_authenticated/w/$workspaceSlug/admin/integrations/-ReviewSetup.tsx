import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useId, type ComponentProps } from "react";
import {
	getConnectionReviewsOptions,
	getLastChangeReviewOptions,
	getWorkspaceQueryKey,
	getWorkspaceSetupQueryKey,
	listWorkspacesQueryKey,
	setConnectionReviewsMutation,
} from "@/api/@tanstack/react-query.gen";
import { ConnectionReviews } from "@/areas/context/connections/admin/integrations/ConnectionReviews";
import { syncPollInterval } from "@/areas/context/connections/lib/sync-poll";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { credentialConfirmation } from "@/routes/_authenticated/-credential-confirmation";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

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
	const id = useId();
	const client = useQueryClient();
	const path = { workspaceSlug, id: connectionId };
	const permissionOptions = getConnectionReviewsOptions({ path });
	const permission = useQuery({ ...permissionOptions, refetchOnMount: "always" });
	useQueryReadRefusal(permissionOptions.queryKey, permission.isError, permission.error);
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
	const choice = useMutation({
		...setConnectionReviewsMutation(),
		onError: (error) => {
			if (!stepUpChallengeOf(error)) {
				toast.error("Couldn’t save the permission to comment", {
					description: problemDetailOf(error),
				});
			}
		},
		// A lost response can follow a committed choice. Read the stored permission and workspace together.
		onSettled: async () => {
			await Promise.all(
				[
					permissionOptions.queryKey,
					latestOptions.queryKey,
					getWorkspaceQueryKey({ path: { workspaceSlug } }),
					getWorkspaceSetupQueryKey({ path: { workspaceSlug } }),
					listWorkspacesQueryKey(),
				].map(async (queryKey) => client.invalidateQueries({ queryKey })),
			);
		},
	});
	const saving = choice.variables?.body.enabled === true ? "allow" : "private";
	return (
		<div id={id} tabIndex={-1}>
			{credentialConfirmation(choice, id) ?? (
				<ConnectionReviews
					source={source}
					reading={reading}
					permission={panelState(permission, ({ enabled }) =>
						permission.isFetchedAfterMount
							? { status: "ready" as const, enabled, reviewsEnabled }
							: { status: "loading" as const },
					)}
					latest={panelState(latest, (change) =>
						latest.isFetchedAfterMount
							? { status: "ready" as const, change }
							: { status: "loading" as const },
					)}
					saving={choice.isPending ? saving : undefined}
					onChange={(enabled) => choice.mutate({ path, body: { enabled } })}
				/>
			)}
		</div>
	);
}
