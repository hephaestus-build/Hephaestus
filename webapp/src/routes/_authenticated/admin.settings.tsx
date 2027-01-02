import { useIsMutating, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import {
	ArchiveRestore,
	Blocks,
	Building2,
	ChartColumn,
	Globe,
	KeyRound,
	Mail,
	ToggleRight,
} from "lucide-react";
import { useState } from "react";
import { usePasskeySettings } from "@/areas/accounts/account/hooks/use-passkey-settings";
import { useRestoreBarrier } from "@/areas/operations/recovery/use-restore-barrier";
import { OrganizationReviewsAndMentoring } from "@/areas/organizations/organization/admin/OrganizationReviewsAndMentoring";
import { OrganizationsCard } from "@/areas/organizations/organization/admin/OrganizationsCard";
import { useOrganizationSettings } from "@/areas/organizations/organization/hooks/use-organization-settings";
import { useReviewsAndMentoring } from "@/areas/organizations/organization/hooks/use-reviews-and-mentoring";
import { SettingsSections } from "@/components/patterns/page/SettingsSections";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { toast } from "@/lib/toast";
import { IntegrationApps } from "./-IntegrationApps";

import {
	adminConfirmPublicAddressMutation,
	adminGetOperatorStatementOptions,
	adminGetOperatorStatementQueryKey,
	adminGetPublicAddressOptions,
	adminGetPublicAddressQueryKey,
	adminHoldProviderChangesMutation,
	adminConfirmRestoreHoldMutation,
	adminHoldRestoreSendsMutation,
	adminUpdateOperatorStatementMutation,
	adminStopRestoreChecksMutation,
	getOperatorStatementQueryKey,
	getPublicUsagePolicyQueryKey,
	resetPublicUsagePolicyMutation,
	updatePublicUsagePolicyMutation,
} from "@/api/@tanstack/react-query.gen";
import type {
	ProblemDetail,
	PublicAddress,
	PublicUsagePolicy,
	RestoreBarrier,
} from "@/api/types.gen";
import { useConfirmAccess } from "@/app/access/use-confirm-access";
import { PasskeySettings } from "@/areas/accounts/account/settings/PasskeySettings";
import {
	PublicAddressCard,
	type PublicAddressCardState,
	type PublicAddressChange,
	type PublicAddressChangeOutcome,
} from "@/areas/operations/installation/admin/address/PublicAddressCard";
import {
	InstanceOperatorStatementCard,
	type InstanceOperatorStatementState,
} from "@/areas/operations/installation/admin/InstanceOperatorStatementCard";
import {
	InstancePublicUsageCard,
	type InstancePublicUsageState,
} from "@/areas/operations/installation/admin/InstancePublicUsageCard";
import {
	publicUsagePolicyOptions,
	publicUsageSaved,
} from "@/areas/operations/installation/public-usage/use-public-usage-published";
import {
	RestoreBarrierCard,
	type RestoreBarrierView,
	type RestoreChange,
	type RestoreChangeOutcome,
} from "@/areas/operations/recovery/admin/RestoreBarrierCard";
import { ConfirmAccessDialog } from "@/components/patterns/access/ConfirmAccessDialog";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { readRetry } from "@/lib/panel-state";
import {
	problemIsRetryable,
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { InstanceEmailContainer } from "@/modules/notifications/delivery/InstanceEmailContainer";
import { instanceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { infiniteListState, usePausedNextPage } from "@/runtime/tanstack-query/infinite-list";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

const SAVE_USAGE = ["updatePublicUsagePolicy"];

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
			waitingSecurityEmails: first?.waitingSecurityEmails ?? 0,
			expiredEmails: first?.expiredEmails ?? 0,
			someNotListed: first?.someNotListed ?? false,
			sends: pages.flatMap((page) => page.sends.content),
		},
	};
}

export const Route = createFileRoute("/_authenticated/admin/settings")({
	head: instanceAdminHead(PAGE_LABELS["instance-settings"]),
	component: WorkspaceSettingsPage,
});

function WorkspaceSettingsPage() {
	const passkeys = usePasskeySettings({ showsCodes: "instance-settings" });
	const queryClient = useQueryClient();
	// Some changes ask for a recent sign-in; the refusal opens that ask instead of a toast.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const organizations = useOrganizationSettings(setChallenge);
	const reviewsAndMentoring = useReviewsAndMentoring(setChallenge);
	const confirmAccess = useConfirmAccess(challenge !== undefined);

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

	// Read on open, after a stop or hold, and on Refresh.
	const { barrierOptions, barrierQuery } = useRestoreBarrier();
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
				{
					hold: "We could not hold sends again. Try again.",
					stop: "We could not stop the checks. Try again.",
					confirm: "We could not release the hold. Refresh the list and try again.",
				}[action],
			),
		);
	}
	const confirmRestoreMutation = useMutation({
		...adminConfirmRestoreHoldMutation(),
		onSuccess: rereadBarrier,
		onError: (error) => barrierFailed("confirm", error),
	});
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

	const usagePolicyOptions = publicUsagePolicyOptions();
	const usagePolicyQuery = useQuery(usagePolicyOptions);
	useQueryReadRefusal(
		usagePolicyOptions.queryKey,
		usagePolicyQuery.isError,
		usagePolicyQuery.error,
	);
	const savingUsage = useIsMutating({ mutationKey: SAVE_USAGE }) > 0;
	const usageSaved = {
		onSuccess: (data: PublicUsagePolicy) => {
			// The answer of the write is the confirmed setting, even if the read after it fails. The switch is free
			// again as soon as the write settles; the read after it runs in the background.
			publicUsageSaved(queryClient, data.allowed);
			queryClient.setQueryData(getPublicUsagePolicyQueryKey(), data);
			toast.success(data.allowed ? "The Statistics page is on" : "The Statistics page is off");
			void queryClient.invalidateQueries({ queryKey: getPublicUsagePolicyQueryKey() });
		},
		onError: (error: ProblemDetail) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			void queryClient.invalidateQueries({ queryKey: getPublicUsagePolicyQueryKey() });
			toast.error(problemDetailOf(error, "We could not change the Statistics page. Try again."));
		},
	};
	const usagePolicyMutation = useMutation({
		...filedUnder(SAVE_USAGE, updatePublicUsagePolicyMutation()),
		...usageSaved,
	});
	const usageResetMutation = useMutation({
		...filedUnder(SAVE_USAGE, resetPublicUsagePolicyMutation()),
		...usageSaved,
	});
	const retryUsagePolicy = readRetry(usagePolicyQuery);
	const usagePolicy =
		usagePolicyQuery.isError && !problemIsRetryable(usagePolicyQuery.error)
			? undefined
			: usagePolicyQuery.data;
	let publicUsage: InstancePublicUsageState = { status: "loading" };
	if (usagePolicy !== undefined) {
		publicUsage = {
			status: "ready",
			allowed: usagePolicy.allowed,
			chosen: usagePolicy.chosen,
			pending: savingUsage,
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
		<PageLayout width="sections">
			<PageHeader
				title={PAGE_LABELS["instance-settings"]}
				description="Manage reviews, delivery, public statistics, and access for this server."
			/>

			<SettingsSections
				cards
				sections={[
					{
						id: "held-sends",
						label: "Sends held after a restore",
						icon: <ArchiveRestore aria-hidden />,
						content: (
							<RestoreBarrierCard
								state={restoreBarrier}
								outcome={barrierOutcome}
								pending={
									stopMutation.isPending ||
									holdMutation.isPending ||
									confirmRestoreMutation.isPending
								}
								onRefresh={() => {
									void barrierQuery.refetch();
								}}
								onConfirm={(change) => {
									setBarrierOutcome(undefined);
									const { heldSince } = change;
									if (change.action === "confirm") {
										confirmRestoreMutation.mutate({ body: { heldSince } });
									} else if (change.action === "hold") {
										holdMutation.mutate({ body: { heldSince, liftedAt: change.liftedAt } });
									} else {
										stopMutation.mutate({ body: { heldSince } });
									}
								}}
							/>
						),
					},
					{
						id: "organizations",
						label: "Organizations",
						icon: <Building2 aria-hidden />,
						content: <OrganizationsCard {...organizations} />,
					},
					{
						id: "reviews-and-mentoring",
						label: "Reviews and Mentoring",
						icon: <ToggleRight aria-hidden />,
						content: <OrganizationReviewsAndMentoring {...reviewsAndMentoring} />,
					},
					{
						id: "integration-apps",
						label: "Integration apps",
						icon: <Blocks aria-hidden />,
						content: <IntegrationApps scope="instance" />,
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
						id: "public-usage",
						label: "Public usage statistics",
						icon: <ChartColumn aria-hidden />,
						content: (
							<InstancePublicUsageCard
								state={publicUsage}
								onAllowedChange={(allowed) => usagePolicyMutation.mutate({ body: { allowed } })}
								onReset={() => usageResetMutation.mutate({})}
							/>
						),
					},
					{
						id: "email",
						label: "Email",
						icon: <Mail aria-hidden />,
						content: <InstanceEmailContainer />,
					},
					{
						id: "passkeys",
						label: "Passkeys",
						icon: <KeyRound aria-hidden />,
						content: <PasskeySettings {...passkeys} level={2} />,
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
