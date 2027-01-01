import { useMutation, useQuery } from "@tanstack/react-query";
import { useId } from "react";

import {
	createConnectionMutation,
	getIntegrationCatalogOptions,
	getWorkspaceOptions,
} from "@/api/@tanstack/react-query.gen";
import { WorkspaceGitHubInstall } from "@/areas/context/connections/admin/integrations/WorkspaceGitHubInstall";
import { selectedScmOffer } from "@/areas/context/connections/lib/settings";
import { useArrived } from "@/components/patterns/details/drawer/use-arrived";
import { queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { credentialConfirmation } from "@/routes/_authenticated/-credential-confirmation";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

/** A tool that is installed at the provider needs one sentence and one button, so it has no level. */
export function InstallConnection({
	workspaceSlug,
	kind,
	title,
	returnFocusId,
	onClose,
}: {
	workspaceSlug: string;
	kind: "GITHUB";
	/** What the dialog adds, as its button on the list says it. */
	title: string;
	/** What takes focus when the dialog closes. */
	returnFocusId: string;
	onClose: () => void;
}) {
	const path = { workspaceSlug };
	const titleId = useId();
	// The address mounts the dialog. A dialog that mounts open takes no focus.
	const { arrived } = useArrived();
	const catalogOptions = getIntegrationCatalogOptions({ path });
	// The link can outlive an offer cached by the list or the menu.
	const catalog = useQuery({ ...catalogOptions, refetchOnMount: "always" });
	useQueryReadRefusal(catalogOptions.queryKey, catalog.isError, catalog.error);
	const workspace = useQuery(getWorkspaceOptions({ path }));
	const offer = selectedScmOffer(catalog.data, kind);
	const connect = useMutation({
		...createConnectionMutation(),
		gcTime: 0,
		onError: (error) => {
			if (offer && !stepUpChallengeOf(error)) {
				toast.error(`Couldn’t connect ${offer.displayName}`, {
					description: problemDetailOf(error),
				});
			}
		},
	});
	const setup = queryLoadState(catalog);
	const loading =
		setup.status === "ready" && (!catalog.isFetchedAfterMount || (!offer && connect.isPending));

	return (
		<WorkspaceGitHubInstall
			open={arrived}
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
			title={title}
			titleId={titleId}
			workspaceName={workspace.data?.displayName ?? workspaceSlug}
			setup={loading ? { status: "loading" } : setup}
			available={offer !== undefined}
			pending={connect.isPending}
			confirmation={credentialConfirmation(connect, titleId)}
			finalFocus={() => document.getElementById(returnFocusId)}
			onInstall={() =>
				connect.mutate(
					{ path, body: { kind } },
					{
						// The per-call callback runs only while this dialog is still open.
						onSuccess: ({ nextAction }) => {
							if (nextAction?.type === "REDIRECT") {
								window.location.assign(nextAction.url);
							} else {
								toast.error("Couldn’t open GitHub. Try again.");
							}
						},
					},
				)
			}
		/>
	);
}
