import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { lazy, Suspense, useId } from "react";
import {
	createConnectionMutation,
	getIntegrationCatalogOptions,
	getInstanceToolsOptions,
	getWorkspaceQueryKey,
	getWorkspaceSetupQueryKey,
	listConnectionsQueryKey,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { CreateConnectionResult } from "@/api/types.gen";
import { selectedScmOffer, type ScmSettings } from "@/areas/connections/lib/settings";
import { GitLabWizardSkeleton } from "@/areas/workspaces/create-workspace/CreateWorkspaceSkeletons";
import {
	LevelHeader,
	type LevelHeaderProps,
} from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { DrawerBody } from "@/components/ui/drawer";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { toolSource } from "@/integrations/tools";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import type { useCredentialDraft } from "@/routes/_authenticated/-credential-confirmation";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

import { MissingConnection } from "./-MissingConnection";

// The steps of one tool load when its setup opens, so the setup of another tool does not carry them.
// A tool that is installed at the provider has no steps here: `InstallConnection` adds it.
const GitLabWizard = lazy(async () => {
	const { GitLabWizard: Wizard } = await import("./-GitLabWizard");
	return { default: Wizard };
});

export function AddRepositoryConnection({
	workspaceSlug,
	kind,
	title,
	draft,
	header,
	onConnected,
}: {
	workspaceSlug: string;
	kind: ScmSettings["kind"];
	/** What the level adds, as its button on the list says it. */
	title: string;
	draft: Parameters<typeof useCredentialDraft>[0];
	header: Pick<LevelHeaderProps, "nested" | "path">;
	/** Replaces this level by the new connection. */
	onConnected: (connectionId: number) => void;
}) {
	const path = { workspaceSlug };
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	const queryClient = useQueryClient();
	const catalogOptions = getIntegrationCatalogOptions({ path });
	// The link can outlive an offer cached by the list or the menu.
	const catalog = useQuery({ ...catalogOptions, refetchOnMount: "always" });
	useQueryReadRefusal(catalogOptions.queryKey, catalog.isError, catalog.error);
	const instanceTools = useQuery({ ...getInstanceToolsOptions(), refetchOnMount: "always" });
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
		onSuccess: async ({ connection }) => {
			if (!connection) {
				return;
			}
			await Promise.all([
				queryClient.invalidateQueries({ queryKey: catalogOptions.queryKey }),
				queryClient.invalidateQueries({ queryKey: listConnectionsQueryKey({ path }) }),
				queryClient.invalidateQueries({ queryKey: getWorkspaceQueryKey({ path }) }),
				queryClient.invalidateQueries({ queryKey: getWorkspaceSetupQueryKey({ path }) }),
				queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() }),
			]);
		},
	});
	const setup = combinePanelStates([queryLoadState(catalog), queryLoadState(instanceTools)]);
	const levelHeader = <LevelHeader {...header} current={title} />;
	const setupName = offer?.displayName ?? toolSource(kind).name;
	if (
		setup.status !== "ready" ||
		!catalog.isFetchedAfterMount ||
		(!offer && connect.isPending) ||
		!instanceTools.isFetchedAfterMount
	) {
		return (
			<>
				{levelHeader}
				<DrawerBody>
					<h3 id={headingId} tabIndex={-1} className="sr-only">
						{title}
					</h3>
					{setup.status === "error" && (
						<QueryErrorAlert
							title={`Couldn’t load ${setupName} setup`}
							{...setup}
							retryRef={retryRef}
						/>
					)}
					{setup.status !== "error" && <GitLabWizardSkeleton />}
				</DrawerBody>
			</>
		);
	}
	const serverUrl = instanceTools.data?.available.find(
		(provider) => provider.kind === kind,
	)?.setupUrl;
	const missing = <MissingConnection workspaceSlug={workspaceSlug} header={header} />;
	if (!offer || kind !== "GITLAB" || !hasText(serverUrl)) {
		return missing;
	}

	// The per-call callback runs only while this level is still open.
	const onSuccess = ({ connection }: CreateConnectionResult) => {
		if (
			connection?.kind !== kind ||
			connection.state !== "ACTIVE" ||
			!Number.isSafeInteger(connection.id) ||
			connection.id <= 0
		) {
			toast.error(`Couldn’t confirm the ${offer.displayName} connection`);
			return;
		}
		toast.success(`${connection.displayName ?? offer.displayName} connected`);
		onConnected(connection.id);
	};
	return (
		<Suspense
			fallback={
				<>
					{levelHeader}
					<DrawerBody>
						<GitLabWizardSkeleton />
					</DrawerBody>
				</>
			}
		>
			<GitLabWizard
				key={serverUrl}
				serverUrl={serverUrl}
				title={title}
				header={header}
				draft={draft}
				write={connect}
				onConnect={(body) => connect.mutate({ path, body }, { onSuccess })}
			/>
		</Suspense>
	);
}
