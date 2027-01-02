import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { lazy, Suspense, useId } from "react";

import type { CreateConnectionResult } from "@/api/types.gen";
import { WorkspaceGitLabSetup } from "@/areas/context/connections/admin/integrations/WorkspaceGitLabSetup";
import {
	connectionCatalog,
	workspaceConnections,
} from "@/areas/context/connections/hooks/connection-cache";
import { connectWithCredential } from "@/areas/context/connections/hooks/connection-changes-cache";
import { workspaceSetup } from "@/areas/context/connections/hooks/setup-cache";
import { selectedScmOffer, type ScmSettings } from "@/areas/context/connections/lib/settings";
import { availableTools } from "@/areas/context/connections/use-create-workspace";
import type { LevelHeaderProps } from "@/components/patterns/details/drawer/LevelHeader";
import { toolSource } from "@/domain/integrations/tools";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import type { useCredentialDraft } from "@/modules/accounts/signin/credential-confirmation";
import {
	workspaceDetailsOptions,
	workspaceListOptions,
} from "@/modules/organizations/workspaces/workspace-cache";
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
	const queryClient = useQueryClient();
	const catalogOptions = connectionCatalog(workspaceSlug);
	// The link can outlive an offer cached by the list or the menu.
	const catalog = useQuery({ ...catalogOptions, refetchOnMount: "always" });
	useQueryReadRefusal(catalogOptions.queryKey, catalog.isError, catalog.error);
	const instanceTools = useQuery({ ...availableTools(), refetchOnMount: "always" });
	const offer = selectedScmOffer(catalog.data, kind);
	const connect = useMutation({
		...connectWithCredential,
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
				queryClient.invalidateQueries({ queryKey: workspaceConnections(workspaceSlug).queryKey }),
				queryClient.invalidateQueries({
					queryKey: workspaceDetailsOptions(path.workspaceSlug).queryKey,
				}),
				queryClient.invalidateQueries({ queryKey: workspaceSetup(workspaceSlug).queryKey }),
				queryClient.invalidateQueries({ queryKey: workspaceListOptions().queryKey }),
			]);
		},
	});
	const setup = combinePanelStates([queryLoadState(catalog), queryLoadState(instanceTools)]);
	const setupName = offer?.displayName ?? toolSource(kind).name;
	const loading = (
		<WorkspaceGitLabSetup
			level={header}
			title={title}
			tool={setupName}
			headingId={headingId}
			setup={setup.status === "error" ? setup : { status: "loading" }}
		/>
	);
	if (
		setup.status !== "ready" ||
		!catalog.isFetchedAfterMount ||
		(!offer && connect.isPending) ||
		!instanceTools.isFetchedAfterMount
	) {
		return loading;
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
		<Suspense fallback={loading}>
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
