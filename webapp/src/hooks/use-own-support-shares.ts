import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	listOwnSupportSharesOptions,
	listOwnSupportSharesQueryKey,
	revokeSupportShareMutation,
} from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { panelState } from "@/components/common/panel-state";
import type { SupportSharesSectionProps } from "@/components/settings/SupportSharesSection";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

/** The reader's support shares for their settings, and the revoke that ends one at once. */
export function useOwnSupportShares(): SupportSharesSectionProps {
	const queryClient = useQueryClient();
	const query = useQuery(listOwnSupportSharesOptions());
	const revoke = useMutation({
		...revokeSupportShareMutation(),
		onSuccess: () => {
			toast.success("Share revoked. The admin can no longer read it.");
		},
		onError: (error) => {
			toast.error("We could not revoke this share", { description: problemDetailOf(error) });
		},
		onSettled: async () => {
			await queryClient.invalidateQueries({ queryKey: listOwnSupportSharesQueryKey() });
		},
	});
	return {
		state: panelState(query, (shares) => ({ status: "ready" as const, shares })),
		revoking: revoke.isPending ? revoke.variables.path.shareId : undefined,
		onRevoke: (shareId) => revoke.mutate({ path: { shareId } }),
	};
}
