import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { Settings2 } from "lucide-react";
import { type ReactNode, useEffect, useState } from "react";
import { definitionFor } from "@/components/common/status-def";
import { usePasskeySettings } from "@/hooks/use-passkey-settings";
import { toast } from "@/lib/toast";

import {
	adminGetInstanceSettingsOptions,
	adminGetInstanceSettingsQueryKey,
	adminGetOperatorStatementOptions,
	adminGetOperatorStatementQueryKey,
	adminUpdateOperatorStatementMutation,
	adminUpdateSilentModeMutation,
	adminSendTestEmailMutation,
	getOperatorStatementQueryKey,
	getPublicActivityPolicyOptions,
	getPublicActivityPolicyQueryKey,
	getPublicUsagePolicyOptions,
	getPublicUsagePolicyQueryKey,
	getPublicUsageQueryKey,
	listWorkspacesQueryKey,
	updatePublicActivityPolicyMutation,
	updatePublicUsagePolicyMutation,
} from "@/api/@tanstack/react-query.gen";
import { EMAIL_TEST_OUTCOME_DEFS } from "@/components/admin/instance/email-test-outcome-defs";
import { InstanceEmailCard } from "@/components/admin/instance/InstanceEmailCard";
import {
	InstanceOperatorStatementCard,
	type InstanceOperatorStatementState,
} from "@/components/admin/instance/InstanceOperatorStatementCard";
import {
	InstancePublicActivityCard,
	type InstancePublicActivityState,
} from "@/components/admin/instance/InstancePublicActivityCard";
import {
	InstancePublicUsageCard,
	type InstancePublicUsageState,
} from "@/components/admin/instance/InstancePublicUsageCard";
import { SilentModeCard } from "@/components/admin/instance/SilentModeCard";
import { ConfirmAccessDialog } from "@/components/auth/ConfirmAccessDialog";
import { queryLoadState } from "@/components/common/panel-state";
import { QueryErrorAlert, queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { PasskeySettings } from "@/components/settings/PasskeySettings";
import { Skeleton } from "@/components/ui/skeleton";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { setPublicUsagePublished } from "@/hooks/use-public-usage-published";
import { instanceAdminHead } from "@/lib/page-title";
import {
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/admin/settings")({
	head: instanceAdminHead("Instance settings"),
	component: WorkspaceSettingsPage,
});

function WorkspaceSettingsPage() {
	const passkeys = usePasskeySettings();
	const queryClient = useQueryClient();
	const settingsOptions = adminGetInstanceSettingsOptions();
	const settingsQuery = useQuery(settingsOptions);
	useQueryReadRefusal(settingsOptions.queryKey, settingsQuery.isError, settingsQuery.error);

	// The statement, silent mode and the public usage switch are one settings row, and its version is
	// the revision of each write. A change to one makes the revision that the others hold stale.
	const refreshRevisions = async () => {
		await Promise.all([
			queryClient.invalidateQueries({ queryKey: adminGetInstanceSettingsQueryKey() }),
			queryClient.invalidateQueries({ queryKey: adminGetOperatorStatementQueryKey() }),
		]);
	};

	const silentModeMutation = useMutation({
		...adminUpdateSilentModeMutation(),
		onSuccess: async (data) => {
			toast.success(
				data.silentModeEngaged
					? "Silent mode is on. Workspace feedback and messages are withheld."
					: "Silent mode is off. Workspace feedback and messages can go out again.",
			);
			// Like the public activity setting below, the saved state reaches the page only through a
			// fresh read.
			await refreshRevisions();
		},
		onError: async (error) => {
			if (problemStatusOf(error) === 412) {
				await refreshRevisions();
				toast.error("The instance settings changed. Check the current state, then try again.");
				return;
			}
			void refreshRevisions();
			toast.error(problemDetailOf(error, "We could not update silent mode. Try again."));
		},
	});

	const testEmailMutation = useMutation({
		...adminSendTestEmailMutation(),
		onSuccess: (data) => {
			const def = definitionFor(EMAIL_TEST_OUTCOME_DEFS, data.outcome);
			if (data.outcome === "SENT") {
				toast.success(`The mail server accepted the test email to ${data.to ?? "your address"}.`);
			} else {
				toast.warning(def.label, { description: def.description });
			}
		},
		onError: (error) => {
			toast.error(problemDetailOf(error, "We could not send the test email. Try again."));
		},
	});

	const policyOptions = getPublicActivityPolicyOptions();
	const policyQuery = useQuery(policyOptions);
	const policyLoad = queryLoadState(policyQuery);
	useQueryReadRefusal(policyOptions.queryKey, policyQuery.isError, policyQuery.error);
	// Changing who may publish asks for a recent sign-in; the refusal opens that ask instead of a toast.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const policyMutation = useMutation({
		...updatePublicActivityPolicyMutation(),
		onSuccess: async (data) => {
			// Whether each workspace's page is live follows the instance.
			void queryClient.invalidateQueries({ queryKey: listWorkspacesQueryKey() });
			toast.success(
				data.allowed
					? "Workspaces can publish their activity page"
					: "Public activity pages are off",
				data.allowed
					? undefined
					: {
							description: "Visitors see the change when they load the page again.",
						},
			);
			// The saved setting reaches the card only through a fresh read, so a read that is refused
			// by the time the change returns stays refused.
			await queryClient.invalidateQueries({ queryKey: getPublicActivityPolicyQueryKey() });
			await refreshRevisions();
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			void queryClient.invalidateQueries({ queryKey: getPublicActivityPolicyQueryKey() });
			void refreshRevisions();
			toast.error(problemDetailOf(error, "We could not change public activity pages. Try again."));
		},
	});
	const retryPolicy = () => {
		void policyQuery.refetch();
	};
	// A refused read shows nothing it read before. A read that can be retried keeps its last answer.
	const policy =
		policyQuery.isError && !queryErrorIsRetryable(policyQuery.error) ? undefined : policyQuery.data;
	let publicActivity: InstancePublicActivityState = { status: "loading" };
	if (policy !== undefined) {
		publicActivity = {
			status: "ready",
			allowed: policy.allowed,
			pending: policyMutation.isPending,
			refreshFailure: policyQuery.isError
				? { error: policyQuery.error, pending: policyQuery.isFetching, onRetry: retryPolicy }
				: undefined,
		};
	} else if (policyLoad.status === "error") {
		publicActivity = policyLoad;
	}

	const statementOptions = adminGetOperatorStatementOptions();
	const statementQuery = useQuery(statementOptions);
	useQueryReadRefusal(statementOptions.queryKey, statementQuery.isError, statementQuery.error);
	const statementMutation = useMutation({
		...adminUpdateOperatorStatementMutation(),
		onSuccess: (data) => {
			// The answer of the write is the saved statement with its new revision.
			queryClient.setQueryData(adminGetOperatorStatementQueryKey(), data);
			void queryClient.invalidateQueries({ queryKey: getOperatorStatementQueryKey() });
			void queryClient.invalidateQueries({ queryKey: adminGetInstanceSettingsQueryKey() });
			toast.success("Statement saved. People read it in their settings.");
		},
		onError: async (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			if (problemStatusOf(error) === 412) {
				// The settings row changed after the form loaded: it starts again from what is saved now.
				await refreshRevisions();
				toast.error(
					"Someone changed the instance settings after you loaded this page. Check the statement, then save again.",
				);
				return;
			}
			toast.error(problemDetailOf(error, "We could not save the statement. Try again."));
		},
	});
	const retryStatement = () => {
		void statementQuery.refetch();
	};
	const statement =
		statementQuery.isError && !queryErrorIsRetryable(statementQuery.error)
			? undefined
			: statementQuery.data;
	let operatorStatement: InstanceOperatorStatementState = { status: "loading" };
	if (statement !== undefined) {
		operatorStatement = {
			status: "ready",
			statement,
			pending: statementMutation.isPending,
			refreshFailure: statementQuery.isError
				? {
						error: statementQuery.error,
						pending: statementQuery.isFetching,
						onRetry: retryStatement,
					}
				: undefined,
		};
	} else if (statementQuery.isError) {
		operatorStatement = { status: "error", error: statementQuery.error, onRetry: retryStatement };
	}

	const usagePolicyOptions = getPublicUsagePolicyOptions();
	const usagePolicyQuery = useQuery(usagePolicyOptions);
	useQueryReadRefusal(
		usagePolicyOptions.queryKey,
		usagePolicyQuery.isError,
		usagePolicyQuery.error,
	);
	const usagePolicyMutation = useMutation({
		...updatePublicUsagePolicyMutation(),
		onSuccess: (data) => {
			// The answer of the write is the confirmed setting, even if the read after it fails. The switch is free
			// again as soon as the write settles; the read after it runs in the background.
			queryClient.setQueryData(getPublicUsagePolicyQueryKey(), data);
			setPublicUsagePublished(data.allowed);
			toast.success(data.allowed ? "Hephaestus in numbers is on" : "Hephaestus in numbers is off", {
				description: "Reload the page after 5 minutes to see the change.",
			});
			void queryClient.invalidateQueries({ queryKey: getPublicUsageQueryKey() });
			void queryClient.invalidateQueries({ queryKey: getPublicUsagePolicyQueryKey() });
			void refreshRevisions();
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			void queryClient.invalidateQueries({ queryKey: getPublicUsagePolicyQueryKey() });
			toast.error(problemDetailOf(error, "We could not change Hephaestus in numbers. Try again."));
		},
	});
	const retryUsagePolicy = () => {
		void usagePolicyQuery.refetch();
	};
	const usagePolicy =
		usagePolicyQuery.isError && !queryErrorIsRetryable(usagePolicyQuery.error)
			? undefined
			: usagePolicyQuery.data;
	// A read of the policy is a newer answer than the page load: the footer link follows it.
	const usagePolicyAllowed = usagePolicyQuery.isSuccess ? usagePolicyQuery.data.allowed : undefined;
	useEffect(() => {
		if (usagePolicyAllowed !== undefined) {
			setPublicUsagePublished(usagePolicyAllowed);
		}
	}, [usagePolicyAllowed]);
	let publicUsage: InstancePublicUsageState = { status: "loading" };
	if (usagePolicy !== undefined) {
		publicUsage = {
			status: "ready",
			allowed: usagePolicy.allowed,
			pending: usagePolicyMutation.isPending,
			withdrawals: usagePolicy.withdrawals,
			withdrawalsUnreadable: usagePolicy.withdrawalsUnreadable,
			refreshFailure: usagePolicyQuery.isError
				? {
						error: usagePolicyQuery.error,
						pending: usagePolicyQuery.isFetching,
						onRetry: retryUsagePolicy,
					}
				: undefined,
		};
	} else if (usagePolicyQuery.isError) {
		publicUsage = { status: "error", error: usagePolicyQuery.error, onRetry: retryUsagePolicy };
	}

	const settings =
		settingsQuery.isError && !queryErrorIsRetryable(settingsQuery.error)
			? undefined
			: settingsQuery.data;
	let body: ReactNode;
	if (settings !== undefined) {
		body = (
			<div className="space-y-4">
				{settingsQuery.isError ? (
					<QueryErrorAlert
						error={settingsQuery.error}
						title="We could not verify the current instance settings"
						onRetry={() => {
							void settingsQuery.refetch();
						}}
					/>
				) : null}
				<SilentModeCard
					key={settings.etag}
					settings={settings}
					isPending={silentModeMutation.isPending}
					releaseDisabled={settingsQuery.isError}
					onEngage={(reason) => silentModeMutation.mutate({ body: { engaged: true, reason } })}
					onRelease={() =>
						silentModeMutation.mutate({
							headers: { "If-Match": settings.etag },
							body: { engaged: false },
						})
					}
				/>
			</div>
		);
	} else if (settingsQuery.isError) {
		body = (
			<QueryErrorAlert
				error={settingsQuery.error}
				title="We could not load instance settings"
				onRetry={() => {
					void settingsQuery.refetch();
				}}
			/>
		);
	} else {
		body = <Skeleton className="h-52 w-full rounded-xl" />;
	}

	return (
		<PageLayout>
			<PageHeader
				icon={<Settings2 />}
				title="Instance settings"
				description="Instance-wide controls. These apply across every workspace and override workspace settings while active."
			/>

			<div className="space-y-4">
				{body}
				<InstanceOperatorStatementCard
					state={operatorStatement}
					onSave={(change) => {
						if (statement !== undefined) {
							statementMutation.mutate({ headers: { "If-Match": statement.etag }, body: change });
						}
					}}
				/>
				<InstancePublicActivityCard
					state={publicActivity}
					onAllowedChange={(allowed) => policyMutation.mutate({ body: { allowed } })}
				/>
				<InstancePublicUsageCard
					state={publicUsage}
					onAllowedChange={(allowed) => usagePolicyMutation.mutate({ body: { allowed } })}
				/>
				<InstanceEmailCard
					isPending={testEmailMutation.isPending}
					result={testEmailMutation.data}
					onSendTest={(to) => testEmailMutation.mutate({ body: { to } })}
				/>
			</div>
			<PasskeySettings {...passkeys} />

			<ConfirmAccessDialog
				open={challenge !== undefined}
				onOpenChange={(open) => {
					if (!open) {
						setChallenge(undefined);
					}
				}}
				maxAgeSeconds={challenge?.maxAgeSeconds}
				providers={confirmAccess.providers}
				loading={confirmAccess.loading}
				error={confirmAccess.error}
				onRetry={confirmAccess.retry}
				retrying={confirmAccess.retrying}
				onSignIn={confirmAccess.signIn}
			/>
		</PageLayout>
	);
}
