import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link } from "@tanstack/react-router";
import { OctagonAlert, Trash2 } from "lucide-react";
import { useState } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import {
	adoptGitHubInstallationMutation,
	adminGetInstanceOverviewQueryKey,
	adminListWorkspacesOptions,
	adminListWorkspacesQueryKey,
	declineGitHubInstallationMutation,
	getProvidersOptions,
	listGitHubInstallationsOptions,
	listWorkspacesQueryKey,
} from "@/api/@tanstack/react-query.gen";
import type { GitHubInstallation, WorkspacePropertiesCreationPolicy } from "@/api/types.gen";
import { AdminGitHubInstallationsTable } from "@/areas/connections/admin/github-installations/AdminGitHubInstallationsTable";
import { FailedEvents } from "@/areas/connections/admin/integrations/FailedEvents";
import { ProviderResourceCleanups } from "@/areas/connections/admin/integrations/ProviderResourceCleanups";
import { useInstallationFailedEvents } from "@/areas/connections/hooks/use-failed-events";
import { useInstanceProviderResourceCleanups } from "@/areas/connections/hooks/use-provider-resource-cleanup";
import { getProviderIcon } from "@/components/icons/integration-provider-icons";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { DocLink } from "@/components/patterns/details/DocLink";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { SettingsSections } from "@/components/patterns/page/SettingsSections";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { filedUnder, pathNumber, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { instanceAdminHead } from "@/lib/page-title";
import { readRetry } from "@/lib/panel-state";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import {
	APP_INSTALLATION_PROVIDER,
	APP_INSTALLATION_PROVIDER_LABEL,
	APP_INSTALLATIONS_LABEL,
	offersAppInstallations,
} from "@/lib/provider/app-installations";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/admin/workspaces/access")({
	head: instanceAdminHead(PAGE_LABELS["workspace-service-access"]),
	component: AdminWorkspaceAccessPage,
});

const DECISION_MUTATION_KEY = ["adminDecideGitHubInstallation"];
const InstallationProviderIcon = getProviderIcon(APP_INSTALLATION_PROVIDER);

const DESCRIPTIONS: Record<WorkspacePropertiesCreationPolicy, string> = {
	ADMIN_ONLY: `Adopt a ${APP_INSTALLATION_PROVIDER_LABEL} App installation to create a workspace with yourself as owner. If it already has a workspace, the workspace and its owners stay the same.`,
	SELF_SERVICE:
		"Hephaestus creates a workspace for each new installation unless the GitHub account already has one. A connection in progress can appear here for about 20 minutes. Disconnected installations stay here until an admin reconnects them.",
};

const path = (installation: GitHubInstallation) => ({
	path: { installationId: installation.installationId },
});

function GitHubInstallationDecisions({
	creationPolicy,
}: {
	creationPolicy?: WorkspacePropertiesCreationPolicy;
}) {
	const queryClient = useQueryClient();
	const listOptions = listGitHubInstallationsOptions();
	const listQuery = useQuery(listOptions);
	useQueryReadRefusal(listOptions.queryKey, listQuery.isError, listQuery.error);
	const list = retainedRead(listQuery);

	const [adopted, setAdopted] = useState<string>();
	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>(undefined);
	const confirmAccess = useConfirmAccess(challenge !== undefined);

	/** A refusal that asks for a fresh sign-in opens that ask instead of a toast. */
	const reportError = (error: unknown, fallback: string) => {
		const stepUp = stepUpChallengeOf(error);
		if (stepUp !== undefined) {
			setChallenge(stepUp);
			return;
		}
		toast.error(problemDetailOf(error, fallback));
	};
	const settle = async () =>
		Promise.all([
			queryClient.invalidateQueries({ queryKey: listOptions.queryKey }),
			queryClient.invalidateQueries({ queryKey: adminGetInstanceOverviewQueryKey() }),
			queryClient.invalidateQueries({ queryKey: adminListWorkspacesQueryKey() }),
			queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() }),
		]);
	const workspaces = useQuery({ ...adminListWorkspacesOptions(), enabled: adopted !== undefined });
	const adoptedWorkspace = workspaces.isError
		? undefined
		: workspaces.data?.find((workspace) => workspace.workspaceSlug === adopted);

	const adoptMutation = useMutation({
		...filedUnder(DECISION_MUTATION_KEY, adoptGitHubInstallationMutation()),
		onSuccess: (installation) => {
			setAdopted(installation.workspaceSlug);
			toast.success(
				installation.accountLogin === undefined
					? "Adopted the installation."
					: `Adopted the installation on ${installation.accountLogin}`,
			);
		},
		onError: (error) => reportError(error, "We could not adopt the installation. Try again."),
		onSettled: settle,
	});
	const declineMutation = useMutation({
		...filedUnder(DECISION_MUTATION_KEY, declineGitHubInstallationMutation()),
		onSuccess: (installation) => {
			toast.success(
				installation.accountLogin === undefined
					? "Declined the installation."
					: `Declined the installation on ${installation.accountLogin}`,
			);
		},
		onError: (error) => reportError(error, "We could not decline the installation. Try again."),
		onSettled: settle,
	});
	const deciding = usePendingMutationIds(DECISION_MUTATION_KEY, (variables) =>
		pathNumber(variables, "installationId"),
	);

	return (
		<Section
			title={APP_INSTALLATIONS_LABEL}
			description={creationPolicy === undefined ? undefined : DESCRIPTIONS[creationPolicy]}
		>
			{adoptedWorkspace && (
				<InlineLink
					render={
						<Link
							to="/admin/workspaces/$workspaceId"
							params={{ workspaceId: String(adoptedWorkspace.id) }}
						/>
					}
				>
					Open {adoptedWorkspace.displayName}
				</InlineLink>
			)}
			<AdminGitHubInstallationsTable
				installations={list.data ?? []}
				state={list.state}
				deciding={deciding}
				onAdopt={(installation) => adoptMutation.mutate(path(installation))}
				onDecline={(installation) => declineMutation.mutate(path(installation))}
			/>

			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setChallenge(undefined);
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...confirmAccess}
			/>
		</Section>
	);
}

function AdminWorkspaceAccessPage() {
	const cleanups = useInstanceProviderResourceCleanups();
	const options = getProvidersOptions();
	const providers = useQuery(options);
	useQueryReadRefusal(options.queryKey, providers.isError, providers.error);
	const available = retainedRead(providers);
	const creationPolicy = available.data?.creationPolicy;
	const showsInstallations = offersAppInstallations(available.data);
	const resourceCleanup = <ProviderResourceCleanups {...cleanups} />;
	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["workspace-service-access"]} />
			{available.state.status === "error" && (
				<QueryErrorAlert
					title="We could not check which services are available"
					error={available.state.error}
					{...readRetry(providers)}
				/>
			)}
			{showsInstallations ? (
				<SettingsSections
					cards
					sections={[
						{
							id: "github-installations",
							label: APP_INSTALLATIONS_LABEL,
							icon: <InstallationProviderIcon aria-hidden />,
							content: <GitHubInstallationDecisions creationPolicy={creationPolicy} />,
						},
						{
							id: "failed-events",
							label: "Failed events",
							icon: <OctagonAlert aria-hidden />,
							content: <InstallationFailedEvents />,
						},
						{
							id: "provider-resource-cleanup",
							label: "Provider resource cleanup",
							icon: <Trash2 aria-hidden />,
							content: resourceCleanup,
						},
					]}
				/>
			) : (
				<div id="provider-resource-cleanup">{resourceCleanup}</div>
			)}
		</PageLayout>
	);
}

function InstallationFailedEvents() {
	const { failedEvents, challenge, closeChallenge } = useInstallationFailedEvents();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	return (
		<Section
			title="Failed events"
			description={
				<>
					These {APP_INSTALLATION_PROVIDER_LABEL} App installation events have no workspace. For
					events in a workspace, open its Integrations page.{" "}
					<DocLink doc="failedEventReplay">Replay a failed webhook event</DocLink>.
				</>
			}
		>
			<FailedEvents {...failedEvents} showErrorClass />
			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						closeChallenge();
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				{...confirmAccess}
			/>
		</Section>
	);
}
