import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useNavigate } from "@tanstack/react-router";
import { useId } from "react";
import {
	createConnectionMutation,
	getIntegrationCatalogOptions,
	getProvidersOptions,
	getWorkspaceQueryKey,
	getWorkspaceSetupQueryKey,
	listQueryKey,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { CreateConnectionResult } from "@/api/types.gen";
import { WorkspaceGitHubInstall } from "@/areas/connections/admin/integrations/WorkspaceGitHubInstall";
import { selectedScmOffer, type ScmSettings } from "@/areas/connections/lib/settings";
import {
	GitLabWizardSkeleton,
	InstallActionSkeleton,
} from "@/areas/workspaces/create-workspace/CreateWorkspaceSkeletons";
import { PageBack, workspaceIntegrationsBackParent } from "@/components/patterns/details/PageBack";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import { combinePanelStates, queryLoadState } from "@/lib/panel-state";
import { problemDetailOf, stepUpChallengeOf } from "@/lib/problem-detail";
import { hasText } from "@/lib/text";
import { toast } from "@/lib/toast";
import {
	credentialConfirmation,
	type useCredentialDraft,
} from "@/routes/_authenticated/-credential-confirmation";
import { GitLabWizard } from "@/routes/_authenticated/-GitLabWizard";
import { MissingConnection } from "@/routes/_authenticated/-provider-resource-cleanup";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export function ScmConnectPage({
	workspaceSlug,
	kind,
	draft,
}: {
	workspaceSlug: string;
	kind: ScmSettings["kind"];
	draft: Parameters<typeof useCredentialDraft>[0];
}) {
	const path = { workspaceSlug };
	const headingId = useId();
	const retryRef = useFocusOnLeave(headingId);
	const queryClient = useQueryClient();
	const navigate = useNavigate();
	const catalogOptions = getIntegrationCatalogOptions({ path });
	// The link can outlive an offer cached by the overview or the menu.
	const catalog = useQuery({ ...catalogOptions, refetchOnMount: "always" });
	useQueryReadRefusal(catalogOptions.queryKey, catalog.isError, catalog.error);
	const providers = useQuery({
		...getProvidersOptions(),
		enabled: kind === "GITLAB",
		refetchOnMount: "always",
	});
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
				queryClient.invalidateQueries({ queryKey: listQueryKey({ path }) }),
				queryClient.invalidateQueries({ queryKey: getWorkspaceQueryKey({ path }) }),
				queryClient.invalidateQueries({ queryKey: getWorkspaceSetupQueryKey({ path }) }),
				queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() }),
			]);
		},
	});
	const back = <PageBack parent={workspaceIntegrationsBackParent(workspaceSlug)} />;
	const gitLab = kind === "GITLAB";
	const setup = combinePanelStates(
		gitLab ? [queryLoadState(catalog), queryLoadState(providers)] : [queryLoadState(catalog)],
	);
	const skeleton = gitLab ? <GitLabWizardSkeleton /> : <InstallActionSkeleton />;
	const header = (
		<PageHeader
			headingId={headingId}
			back={back}
			title={gitLab ? "Connect GitLab" : "Connect GitHub"}
		/>
	);
	if (
		setup.status !== "ready" ||
		!catalog.isFetchedAfterMount ||
		(!offer && connect.isPending) ||
		(gitLab && !providers.isFetchedAfterMount)
	) {
		return (
			<PageLayout width="reading">
				{header}
				{setup.status === "error" ? (
					<QueryErrorAlert
						title="Couldn’t load the connection setup"
						{...setup}
						retryRef={retryRef}
					/>
				) : (
					skeleton
				)}
			</PageLayout>
		);
	}
	if (!offer) {
		return <MissingConnection workspaceSlug={workspaceSlug} />;
	}

	// The per-call callback runs only while this setup page is still open.
	const onSuccess = ({ connection, nextAction }: CreateConnectionResult) => {
		if (!gitLab) {
			if (nextAction?.type === "REDIRECT") {
				window.location.assign(nextAction.url);
			} else {
				toast.error("Couldn’t open GitHub. Try again.");
			}
			return;
		}
		if (
			connection?.kind !== kind ||
			connection.state !== "ACTIVE" ||
			!Number.isSafeInteger(connection.id) ||
			connection.id <= 0
		) {
			toast.error("Couldn’t confirm the GitLab connection");
			return;
		}
		toast.success("GitLab connected");
		void navigate({
			to: "/w/$workspaceSlug/admin/integrations/scm",
			params: path,
			search: { connectionId: connection.id },
			replace: true,
		});
	};
	if (gitLab) {
		const serverUrl = providers.data?.available.find(
			(provider) => provider.kind === kind,
		)?.setupUrl;
		if (!hasText(serverUrl)) {
			return <MissingConnection workspaceSlug={workspaceSlug} />;
		}
		return (
			<GitLabWizard
				key={serverUrl}
				serverUrl={serverUrl}
				workspaceSlug={workspaceSlug}
				headingId={headingId}
				back={back}
				draft={draft}
				write={connect}
				onConnect={(body) => connect.mutate({ path, body }, { onSuccess })}
			/>
		);
	}
	return (
		<PageLayout width="reading">
			{header}
			{credentialConfirmation(connect, headingId) ?? (
				<WorkspaceGitHubInstall
					workspaceSlug={workspaceSlug}
					pending={connect.isPending}
					onInstall={() => connect.mutate({ path, body: { kind } }, { onSuccess })}
				/>
			)}
		</PageLayout>
	);
}
