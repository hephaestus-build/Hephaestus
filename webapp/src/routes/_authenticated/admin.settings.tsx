import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { Settings2 } from "lucide-react";
import { useEffect, useState } from "react";
import { usePasskeySettings } from "@/areas/accounts/hooks/use-passkey-settings";
import { toast } from "@/lib/toast";

import {
	adminConfirmPublicAddressMutation,
	adminGetOperatorStatementOptions,
	adminGetOperatorStatementQueryKey,
	adminGetPublicAddressOptions,
	adminGetPublicAddressQueryKey,
	adminGetRestoreBarrierInfiniteOptions,
	adminGetSilentModeOptions,
	adminHoldProviderChangesMutation,
	adminHoldRestoreSendsMutation,
	adminUpdateOperatorStatementMutation,
	adminUpdateSilentModeMutation,
	adminSendTestEmailMutation,
	adminStopRestoreChecksMutation,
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
import type { PublicAddress, RestoreBarrier, SilentMode } from "@/api/types.gen";
import { ConfirmAccessDialog } from "@/areas/accounts/auth/ConfirmAccessDialog";
import { PasskeySettings } from "@/areas/accounts/settings/PasskeySettings";
import {
	PublicAddressCard,
	type PublicAddressCardState,
	type PublicAddressChange,
	type PublicAddressChangeOutcome,
} from "@/areas/connections/admin/instance/PublicAddressCard";
import { SilentModeCard } from "@/areas/delivery/admin/instance/SilentModeCard";
import { InstanceEmailCard } from "@/areas/operations/admin/instance/InstanceEmailCard";
import {
	InstanceOperatorStatementCard,
	type InstanceOperatorStatementState,
} from "@/areas/operations/admin/instance/InstanceOperatorStatementCard";
import {
	InstancePublicUsageCard,
	type InstancePublicUsageState,
} from "@/areas/operations/admin/instance/InstancePublicUsageCard";
import {
	RestoreBarrierCard,
	type RestoreBarrierView,
	type RestoreChange,
	type RestoreChangeOutcome,
} from "@/areas/operations/admin/instance/RestoreBarrierCard";
import { setPublicUsagePublished } from "@/areas/operations/hooks/use-public-usage-published";
import {
	InstancePublicActivityCard,
	type InstancePublicActivityState,
} from "@/areas/workspaces/admin/instance/InstancePublicActivityCard";
import { panelState, queryLoadState, readRetry } from "@/components/common/panel-state";
import { QueryErrorAlert, queryErrorIsRetryable } from "@/components/common/QueryErrorAlert";
import { PageHeader } from "@/components/layout/PageHeader";
import { PageLayout } from "@/components/layout/PageLayout";
import { useConfirmAccess } from "@/hooks/use-confirm-access";
import { asDate } from "@/lib/dates";
import { instanceAdminHead } from "@/lib/page-title";
import {
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { nextCursorOf } from "@/runtime/tanstack-query/list-pages";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const RESTORE_SENDS_PAGE = 50;

/** The entity tag of silent mode has no order, so the time of the change tells which state is newer. */
function changedLater(read: SilentMode | undefined, saved: SilentMode) {
	const readAt = asDate(read?.changedAt);
	const savedAt = asDate(saved.changedAt);
	return readAt !== undefined && savedAt !== undefined && readAt > savedAt;
}

/** The barrier of the first page, with the sends of every loaded page. */
function restoreBarrierView(pages: RestoreBarrier[]): { barrier: RestoreBarrierView } {
	const [first] = pages;
	return {
		barrier: {
			state: first?.state ?? "NONE",
			heldSince: first?.heldSince,
			liftedAt: first?.liftedAt,
			counts: first?.counts ?? [],
			liftCounts: first?.liftCounts,
			someNotListed: first?.someNotListed ?? false,
			sends: pages.flatMap((page) => page.sends.content),
		},
	};
}

export const Route = createFileRoute("/_authenticated/admin/settings")({
	head: instanceAdminHead("Instance settings"),
	component: WorkspaceSettingsPage,
});

function WorkspaceSettingsPage() {
	const passkeys = usePasskeySettings();
	const queryClient = useQueryClient();
	const silentModeOptions = adminGetSilentModeOptions();
	const silentModeQuery = useQuery(silentModeOptions);
	useQueryReadRefusal(silentModeOptions.queryKey, silentModeQuery.isError, silentModeQuery.error);
	const refreshSilentMode = async () =>
		queryClient.invalidateQueries({ queryKey: silentModeOptions.queryKey });

	// Some changes ask for a recent sign-in; the refusal opens that ask instead of a toast.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const confirmAccess = useConfirmAccess(challenge !== undefined);
	const silentModeMutation = useMutation({
		...adminUpdateSilentModeMutation(),
		onSuccess: (data) => {
			// The answer of the write is the confirmed state, also when the read after it fails or hangs. A read that is
			// refused by the time the change returns stays refused, and a read of a later change stays.
			const readError = queryClient.getQueryState(silentModeOptions.queryKey)?.error;
			const read = queryClient.getQueryData(silentModeOptions.queryKey);
			const later = changedLater(read, data);
			if (!later && (readError == null || queryErrorIsRetryable(readError))) {
				queryClient.setQueryData(silentModeOptions.queryKey, data);
			}
			if (later && read?.engaged !== data.engaged) {
				toast.info("Silent mode changed again after you saved it. Check the current state.");
			} else {
				toast.success(
					data.engaged
						? "Silent mode is on. Workspace feedback and messages are withheld."
						: "Silent mode is off. Workspace feedback and messages can go out again.",
				);
			}
			void refreshSilentMode();
		},
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			void refreshSilentMode();
			toast.error(
				problemStatusOf(error) === 412
					? "Silent mode changed. Check the current state, then try again."
					: problemDetailOf(error, "We could not update silent mode. Try again."),
			);
		},
	});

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
						...retryStatement,
					}
				: undefined,
		};
	} else if (statementQuery.isError) {
		operatorStatement = { status: "error", error: statementQuery.error, ...retryStatement };
	}

	// Read on open, after a stop or hold, and on Refresh.
	const barrierOptions = adminGetRestoreBarrierInfiniteOptions({
		query: { size: RESTORE_SENDS_PAGE },
	});
	const barrierQuery = useInfiniteQuery({
		...barrierOptions,
		initialPageParam: { query: { cursor: undefined } },
		getNextPageParam: ({ sends }) => nextCursorOf(sends),
	});
	useQueryReadRefusal(barrierOptions.queryKey, barrierQuery.isError, barrierQuery.error);
	const barrierPausedNextPage = usePausedNextPage(
		barrierOptions.queryKey,
		barrierQuery.fetchStatus,
	);
	const restoreBarrier = infiniteListState(barrierQuery, restoreBarrierView, barrierPausedNextPage);
	const [barrierOutcome, setBarrierOutcome] = useState<RestoreChangeOutcome>();
	const rereadBarrier = async () =>
		queryClient.invalidateQueries({ queryKey: barrierOptions.queryKey });
	function barrierFailed(action: RestoreChange["action"], error: unknown) {
		const stepUp = stepUpChallengeOf(error);
		if (stepUp) {
			setChallenge(stepUp);
			return;
		}
		const status = problemStatusOf(error);
		if (status === 409) {
			setBarrierOutcome({ status: "changed", action });
			void rereadBarrier();
			return;
		}
		if (status === 503) {
			setBarrierOutcome({ status: "unavailable", action });
			return;
		}
		toast.error(
			problemDetailOf(
				error,
				action === "hold"
					? "We could not hold sends again. Try again."
					: "We could not stop the checks. Try again.",
			),
		);
	}
	const stopMutation = useMutation({
		...adminStopRestoreChecksMutation(),
		onSuccess: (data) => {
			setBarrierOutcome({ status: "stopped", ...data });
			void rereadBarrier();
		},
		onError: (error) => barrierFailed("stop", error),
	});
	const holdMutation = useMutation({
		...adminHoldRestoreSendsMutation(),
		onSuccess: ({ marked }) => {
			setBarrierOutcome({ status: "held", marked });
			void rereadBarrier();
		},
		onError: (error) => barrierFailed("hold", error),
	});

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
		addressQuery.isError && !queryErrorIsRetryable(addressQuery.error)
			? undefined
			: addressQuery.data;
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
						...retryUsagePolicy,
					}
				: undefined,
		};
	} else if (usagePolicyQuery.isError) {
		publicUsage = { status: "error", error: usagePolicyQuery.error, ...retryUsagePolicy };
	}

	const silentMode =
		silentModeQuery.isError && !queryErrorIsRetryable(silentModeQuery.error)
			? undefined
			: silentModeQuery.data;
	// The brake does not wait for the first read, because a read that hangs never fails.
	const body = (
		<div className="space-y-4">
			{silentModeQuery.isError ? (
				<QueryErrorAlert
					error={silentModeQuery.error}
					title={
						silentMode === undefined
							? "We could not load instance settings"
							: "We could not verify the current instance settings"
					}
					retrySubject="instance settings"
					{...readRetry(silentModeQuery)}
				/>
			) : null}
			{silentMode !== undefined ||
			!silentModeQuery.isError ||
			queryErrorIsRetryable(silentModeQuery.error) ? (
				<SilentModeCard
					silentMode={silentMode}
					reading={silentModeQuery.isPending}
					pending={silentModeMutation.isPending}
					releaseDisabled={silentMode === undefined || silentModeQuery.isError}
					onEngage={(reason, onSaved) =>
						silentModeMutation.mutate({ body: { engaged: true, reason } }, { onSuccess: onSaved })
					}
					onRelease={(close) => {
						if (silentMode !== undefined) {
							silentModeMutation.mutate(
								{ headers: { "If-Match": silentMode.etag }, body: { engaged: false } },
								{
									onSuccess: close,
									onError: (error) => {
										if (stepUpChallengeOf(error)) {
											close();
										}
									},
								},
							);
						}
					}}
				/>
			) : null}
		</div>
	);

	return (
		<PageLayout>
			<PageHeader
				icon={<Settings2 />}
				title="Instance settings"
				description="Instance-wide controls. These apply across every workspace and override workspace settings while active."
			/>

			<div className="space-y-4">
				{body}
				<RestoreBarrierCard
					state={restoreBarrier}
					outcome={barrierOutcome}
					pending={stopMutation.isPending || holdMutation.isPending}
					onRefresh={() => {
						void barrierQuery.refetch();
					}}
					onConfirm={(change) => {
						setBarrierOutcome(undefined);
						const { heldSince } = change;
						if (change.action === "hold") {
							holdMutation.mutate({ body: { heldSince, liftedAt: change.liftedAt } });
						} else {
							stopMutation.mutate({ body: { heldSince } });
						}
					}}
				/>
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
					onAllowedChange={(allowed) => {
						if (policy !== undefined) {
							policyMutation.mutate({ headers: { "If-Match": policy.etag }, body: { allowed } });
						}
					}}
				/>
				<InstancePublicUsageCard
					state={publicUsage}
					onAllowedChange={(allowed) => usagePolicyMutation.mutate({ body: { allowed } })}
				/>
				<InstanceEmailCard
					state={emailState}
					pending={testEmailMutation.isPending}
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
