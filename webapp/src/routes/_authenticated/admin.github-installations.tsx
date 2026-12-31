import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { useState } from "react";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { retainedRead } from "@/runtime/tanstack-query/retained-read";

import {
	adoptGitHubInstallationMutation,
	declineGitHubInstallationMutation,
	getInstanceToolsOptions,
	listGitHubInstallationsOptions,
} from "@/api/@tanstack/react-query.gen";
import type { GitHubInstallation, WorkspacePropertiesCreationPolicy } from "@/api/types.gen";
import { AdminGitHubInstallationsTable } from "@/areas/connections/admin/github-installations/AdminGitHubInstallationsTable";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { filedUnder, pathNumber, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { instanceAdminHead } from "@/lib/page-title";
import { problemDetailOf, type StepUpChallenge, stepUpChallengeOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/admin/github-installations")({
	head: instanceAdminHead(PAGE_LABELS["github-installations"]),
	component: AdminGitHubInstallationsPage,
});

const DECISION_MUTATION_KEY = ["adminDecideGitHubInstallation"];

const DESCRIPTIONS: Record<WorkspacePropertiesCreationPolicy, string> = {
	ADMIN_ONLY:
		"Adopt a GitHub App installation to create a workspace with yourself as owner. If it already has a workspace, the workspace and its owners stay the same.",
	SELF_SERVICE:
		"Hephaestus creates a workspace for each new installation unless the GitHub account already has one. A connection in progress can appear here for about 20 minutes. Disconnected installations stay here until an admin reconnects them.",
};

const path = (installation: GitHubInstallation) => ({
	path: { installationId: installation.installationId },
});

function AdminGitHubInstallationsPage() {
	const queryClient = useQueryClient();
	const listOptions = listGitHubInstallationsOptions();
	const listQuery = useQuery(listOptions);
	const instanceTools = useQuery(getInstanceToolsOptions());
	const creationPolicy = instanceTools.data?.creationPolicy;
	useQueryReadRefusal(listOptions.queryKey, listQuery.isError, listQuery.error);
	const list = retainedRead(listQuery);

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
	const settle = async () => queryClient.invalidateQueries({ queryKey: listOptions.queryKey });

	const adoptMutation = useMutation({
		...filedUnder(DECISION_MUTATION_KEY, adoptGitHubInstallationMutation()),
		onSuccess: (installation) => {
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
		<PageLayout>
			<PageHeader
				title={PAGE_LABELS["github-installations"]}
				description={
					creationPolicy === undefined
						? "Review pending GitHub App installations and previous decisions."
						: DESCRIPTIONS[creationPolicy]
				}
			/>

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
		</PageLayout>
	);
}
