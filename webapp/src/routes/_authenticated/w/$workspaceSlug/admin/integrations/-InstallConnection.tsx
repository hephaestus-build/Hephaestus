import { useMutation, useQuery } from "@tanstack/react-query";
import { useId } from "react";

import {
	createConnectionMutation,
	getIntegrationCatalogOptions,
	getWorkspaceOptions,
} from "@/api/@tanstack/react-query.gen";
import { WorkspaceGitHubInstall } from "@/areas/connections/admin/integrations/WorkspaceGitHubInstall";
import { selectedScmOffer } from "@/areas/connections/lib/settings";
import { InstallActionSkeleton } from "@/areas/workspaces/create-workspace/CreateWorkspaceSkeletons";
import { useArrived } from "@/components/patterns/details/drawer/use-arrived";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Dialog, DialogContent, DialogHeader, DialogTitle } from "@/components/ui/dialog";
import { LevelNotAvailable } from "@/integrations/levels/LevelStates";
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
		setup.status === "loading" ||
		(setup.status === "ready" && (!catalog.isFetchedAfterMount || (!offer && connect.isPending)));

	let body = <LevelNotAvailable what="connection" />;
	if (setup.status === "error") {
		body = <QueryErrorAlert title={`Couldn’t load ${title.toLowerCase()}`} {...setup} />;
	} else if (loading) {
		body = <InstallActionSkeleton />;
	} else if (offer) {
		body = credentialConfirmation(connect, titleId) ?? (
			<WorkspaceGitHubInstall
				workspaceName={workspace.data?.displayName ?? workspaceSlug}
				pending={connect.isPending}
				onInstall={() =>
					connect.mutate(
						{ path, body: { kind } },
						{
							// The per-call callback runs only while this dialog is still open.
							onSuccess: ({ nextAction }) => {
								if (nextAction?.type === "REDIRECT") {
									window.location.assign(nextAction.url);
								} else {
									toast.error(`Couldn’t open ${offer.displayName}. Try again.`);
								}
							},
						},
					)
				}
			/>
		);
	}

	return (
		<Dialog
			open={arrived}
			onOpenChange={(open) => {
				if (!open) {
					onClose();
				}
			}}
		>
			<DialogContent finalFocus={() => document.getElementById(returnFocusId)}>
				<DialogHeader>
					<DialogTitle id={titleId} tabIndex={-1}>
						{title}
					</DialogTitle>
				</DialogHeader>
				<div className="flex flex-col gap-4">{body}</div>
			</DialogContent>
		</Dialog>
	);
}
