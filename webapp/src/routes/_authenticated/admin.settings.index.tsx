import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, redirect } from "@tanstack/react-router";
import { Building2, ChartColumn, Globe, KeyRound, Mail, Radio } from "lucide-react";
import { useEffect, useState } from "react";
import { SettingsSections } from "@/components/patterns/page/SettingsSections";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { toast } from "@/lib/toast";

import {
	adminConfirmPublicAddressMutation,
	adminGetOperatorStatementOptions,
	adminGetOperatorStatementQueryKey,
	adminGetPublicAddressOptions,
	adminGetPublicAddressQueryKey,
	adminHoldProviderChangesMutation,
	adminUpdateOperatorStatementMutation,
	adminSendTestEmailMutation,
	getEmailStatusOptions,
	getEmailStatusQueryKey,
	getOperatorStatementQueryKey,
	getPublicActivityPolicyOptions,
	getPublicUsagePolicyOptions,
	getPublicUsagePolicyQueryKey,
	getPublicUsageQueryKey,
	listWorkspacesQueryKey,
	updatePublicActivityPolicyMutation,
	updatePublicUsagePolicyMutation,
} from "@/api/@tanstack/react-query.gen";
import type { PublicAddress } from "@/api/types.gen";
import {
	InstanceOperatorStatementCard,
	type InstanceOperatorStatementState,
} from "@/areas/accounts/admin/instance/InstanceOperatorStatementCard";
import {
	PublicAddressCard,
	type PublicAddressCardState,
	type PublicAddressChange,
	type PublicAddressChangeOutcome,
} from "@/areas/connections/admin/instance/PublicAddressCard";
import { InstanceEmailCard } from "@/areas/operations/admin/instance/InstanceEmailCard";
import {
	InstancePublicUsageCard,
	type InstancePublicUsageState,
} from "@/areas/operations/admin/instance/InstancePublicUsageCard";
import { setPublicUsagePublished } from "@/areas/operations/hooks/use-public-usage-published";
import {
	InstancePublicActivityCard,
	type InstancePublicActivityState,
} from "@/areas/workspaces/admin/instance/InstancePublicActivityCard";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Button } from "@/components/ui/button";
import { Card, CardAction, CardHeader, CardTitle } from "@/components/ui/card";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { instanceAdminHead } from "@/lib/page-title";
import { panelState, queryLoadState, readRetry } from "@/lib/panel-state";
import {
	problemIsRetryable,
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/admin/settings/")({
	head: instanceAdminHead(PAGE_LABELS["instance-settings"]),
	beforeLoad: ({ location, search }) => {
		if (["silent-mode", "held-sends", "configuration", "release"].includes(location.hash)) {
			throw redirect({ to: "/admin", search, hash: location.hash, replace: true });
		}
	},
	component: InstanceSettingsPage,
});

function InstanceSettingsPage() {
	const queryClient = useQueryClient();

	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);

	const emailState = panelState(useQuery(getEmailStatusOptions()), (email) => ({
		status: "ready" as const,
		email,
	}));

	const testEmailMutation = useMutation({
		...adminSendTestEmailMutation(),
		// A test email is the newest email too.
		onSettled: () => {
			void queryClient.invalidateQueries({ queryKey: getEmailStatusQueryKey() });
		},
		// The card reports each outcome. Only a failed request gets a toast, so no outcome is reported twice.
		onError: (error) => {
			toast.error(problemDetailOf(error, "We could not send the test email. Try again."));
		},
	});

	const policyOptions = getPublicActivityPolicyOptions();
	const policyQuery = useQuery(policyOptions);
	const policyLoad = queryLoadState(policyQuery);
	useQueryReadRefusal(policyOptions.queryKey, policyQuery.isError, policyQuery.error);
	// The choice has a revision of its own, so no other setting makes it stale.
	const refreshPolicy = async () =>
		queryClient.invalidateQueries({ queryKey: policyOptions.queryKey });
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
			await refreshPolicy();
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			void refreshPolicy();
			toast.error(
				problemStatusOf(error) === 412
					? "The public activity setting changed. Check the current state, then try again."
					: problemDetailOf(error, "We could not change public activity pages. Try again."),
			);
		},
	});
	const retryPolicy = () => {
		void policyQuery.refetch();
	};
	// A refused read shows nothing it read before. A read that can be retried keeps its last answer.
	const policy =
		policyQuery.isError && !problemIsRetryable(policyQuery.error) ? undefined : policyQuery.data;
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
	const refreshStatement = async () =>
		queryClient.invalidateQueries({ queryKey: statementOptions.queryKey });
	const statementMutation = useMutation({
		...adminUpdateOperatorStatementMutation(),
		onSuccess: (data) => {
			// The answer of the write is the saved statement with its new revision.
			queryClient.setQueryData(adminGetOperatorStatementQueryKey(), data);
			void queryClient.invalidateQueries({ queryKey: getOperatorStatementQueryKey() });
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
				await refreshStatement();
				toast.error(
					"Someone changed the instance settings after you loaded this page. Check the statement, then save again.",
				);
				return;
			}
			toast.error(problemDetailOf(error, "We could not save the statement. Try again."));
		},
	});
	const retryStatement = readRetry(statementQuery);
	const statement =
		statementQuery.isError && !problemIsRetryable(statementQuery.error)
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
						...retryStatement,
					}
				: undefined,
		};
	} else if (statementQuery.isError) {
		operatorStatement = { status: "error", error: statementQuery.error, ...retryStatement };
	}

	const addressOptions = adminGetPublicAddressOptions();
	const addressQuery = useQuery(addressOptions);
	useQueryReadRefusal(addressOptions.queryKey, addressQuery.isError, addressQuery.error);
	const [addressOutcome, setAddressOutcome] = useState<PublicAddressChangeOutcome>();
	async function addressChanged(address: PublicAddress, status: "confirmed" | "held") {
		// A read started before the decision can still return the previous revision.
		await queryClient.cancelQueries({ queryKey: addressOptions.queryKey });
		queryClient.setQueryData(addressOptions.queryKey, address);
		setAddressOutcome({ status });
	}
	function addressFailed(action: PublicAddressChange["action"], error: unknown) {
		const stepUp = stepUpChallengeOf(error);
		if (stepUp) {
			setChallenge(stepUp);
			return;
		}
		const status = problemStatusOf(error);
		if (status === 409 || status === 412) {
			setAddressOutcome({ status: "changed" });
			void queryClient.invalidateQueries({ queryKey: adminGetPublicAddressQueryKey() });
			return;
		}
		if (status === 503) {
			setAddressOutcome({ status: "unavailable", action });
			return;
		}
		toast.error(
			problemDetailOf(
				error,
				action === "hold"
					? "We could not hold changes again. Try again."
					: "We could not confirm the address. Try again.",
			),
		);
	}
	const confirmAddressMutation = useMutation({
		...adminConfirmPublicAddressMutation(),
		onSuccess: async (data) => addressChanged(data, "confirmed"),
		onError: (error) => addressFailed("move", error),
	});
	const holdChangesMutation = useMutation({
		...adminHoldProviderChangesMutation(),
		onSuccess: async (data) => addressChanged(data, "held"),
		onError: (error) => addressFailed("hold", error),
	});
	const retryAddress = readRetry(addressQuery);
	const address =
		addressQuery.isError && !problemIsRetryable(addressQuery.error) ? undefined : addressQuery.data;
	let publicAddress: PublicAddressCardState = { status: "loading" };
	if (address !== undefined) {
		publicAddress = {
			status: "ready",
			address,
			refreshFailure: addressQuery.isError
				? { error: addressQuery.error, ...retryAddress }
				: undefined,
		};
	} else if (addressQuery.isError) {
		publicAddress = { status: "error", error: addressQuery.error, ...retryAddress };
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
			// The switch and the statement are one settings row, whose version is the revision of the statement.
			void refreshStatement();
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
	const retryUsagePolicy = readRetry(usagePolicyQuery);
	const usagePolicy =
		usagePolicyQuery.isError && !problemIsRetryable(usagePolicyQuery.error)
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
						...retryUsagePolicy,
					}
				: undefined,
		};
	} else if (usagePolicyQuery.isError) {
		publicUsage = { status: "error", error: usagePolicyQuery.error, ...retryUsagePolicy };
	}

	return (
		<PageLayout>
			<PageHeader title={PAGE_LABELS["instance-settings"]} />

			<SettingsSections
				cards
				sections={[
					{
						id: "passkeys",
						label: "Your passkeys",
						icon: <KeyRound aria-hidden />,
						content: (
							<Card>
								<CardHeader>
									<CardTitle>Your passkeys</CardTitle>
									<CardAction>
										<Button variant="outline" render={<Link to="/settings" hash="passkeys" />}>
											Manage passkeys
										</Button>
									</CardAction>
								</CardHeader>
							</Card>
						),
					},
					{
						id: "public-address",
						label: "Public address",
						icon: <Globe aria-hidden />,
						content: (
							<PublicAddressCard
								state={publicAddress}
								outcome={addressOutcome}
								pending={confirmAddressMutation.isPending || holdChangesMutation.isPending}
								onConfirm={(change) => {
									setAddressOutcome(undefined);
									if (change.action === "hold") {
										holdChangesMutation.mutate({});
									} else {
										confirmAddressMutation.mutate({
											headers: { "If-Match": change.etag },
											body: { address: change.address },
										});
									}
								}}
							/>
						),
					},
					{
						id: "operator",
						label: "Who runs this server",
						icon: <Building2 aria-hidden />,
						content: (
							<InstanceOperatorStatementCard
								state={operatorStatement}
								onSave={(change) => {
									if (statement !== undefined) {
										statementMutation.mutate({
											headers: { "If-Match": statement.etag },
											body: change,
										});
									}
								}}
							/>
						),
					},
					{
						id: "public-activity",
						label: "Public activity pages",
						icon: <Radio aria-hidden />,
						content: (
							<InstancePublicActivityCard
								state={publicActivity}
								onAllowedChange={(allowed) => {
									if (policy !== undefined) {
										policyMutation.mutate({
											headers: { "If-Match": policy.etag },
											body: { allowed },
										});
									}
								}}
							/>
						),
					},
					{
						id: "public-usage",
						label: "Public usage statistics",
						icon: <ChartColumn aria-hidden />,
						content: (
							<InstancePublicUsageCard
								state={publicUsage}
								onAllowedChange={(allowed) => usagePolicyMutation.mutate({ body: { allowed } })}
							/>
						),
					},
					{
						id: "email",
						label: "Email",
						icon: <Mail aria-hidden />,
						content: (
							<InstanceEmailCard
								state={emailState}
								pending={testEmailMutation.isPending}
								result={testEmailMutation.data}
								onSendTest={(to) => testEmailMutation.mutate({ body: { to } })}
							/>
						),
					},
				]}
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
