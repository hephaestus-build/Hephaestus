import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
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
import { SettingsSections } from "@/components/patterns/page/SettingsSections";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { toast } from "@/lib/toast";
import { InstanceAppsContainer } from "@/modules/accounts/clients/InstanceAppsContainer";
import { usePasskeySettings } from "@/modules/accounts/signin/use-passkey-settings";
import { useRestoreChanges } from "@/modules/operations/recovery/use-restore-changes";
import { OrganizationReviewsAndMentoring } from "@/modules/organizations/organization/OrganizationReviewsAndMentoring";
import { OrganizationsCard } from "@/modules/organizations/organization/OrganizationsCard";
import { useOrganizationSettings } from "@/modules/organizations/organization/use-organization-settings";
import { StartEmergencyAccessContainer } from "@/modules/organizations/workspaces/StartEmergencyAccessContainer";
import { useReviewsAndMentoring } from "./-use-reviews-and-mentoring";

import type { PublicAddress } from "@/api/types.gen";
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
import { OperatorStatementContainer } from "@/modules/accounts/account/OperatorStatementContainer";
import { PasskeySettings } from "@/modules/accounts/signin/PasskeySettings";
import { useRecentSignIn } from "@/modules/accounts/signin/use-recent-sign-in";
import {
	addressChange,
	publicAddressOptions,
} from "@/modules/context/connections/public-address-cache";
import { InstanceEmailContainer } from "@/modules/notifications/delivery/InstanceEmailContainer";
import { InstancePublicUsageCard } from "@/modules/operations/installation/InstancePublicUsageCard";
import {
	PublicAddressCard,
	type PublicAddressCardState,
	type PublicAddressChange,
	type PublicAddressChangeOutcome,
} from "@/modules/operations/installation/PublicAddressCard";
import { usePublicUsagePolicy } from "@/modules/operations/installation/use-public-usage-policy";
import { RestoreBarrierCard } from "@/modules/operations/recovery/RestoreBarrierCard";
import { instanceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/admin/settings")({
	head: instanceAdminHead(PAGE_LABELS["instance-settings"]),
	component: WorkspaceSettingsPage,
});

function WorkspaceSettingsPage() {
	const passkeys = usePasskeySettings({ showsCodes: "instance-settings" });
	const queryClient = useQueryClient();
	// Some changes ask for a recent sign-in; the refusal opens that ask instead of a toast.
	const [challenge, setChallenge] = useState<StepUpChallenge>();
	const organizations = useOrganizationSettings(setChallenge, (organization, close) => (
		<StartEmergencyAccessContainer
			organization={organization}
			onCancel={close}
			onSignInNeeded={setChallenge}
		/>
	));
	const reviewsAndMentoring = useReviewsAndMentoring(setChallenge);
	const confirmAccess = useRecentSignIn(challenge !== undefined);

	const restoreChanges = useRestoreChanges(setChallenge);

	const addressOptions = publicAddressOptions();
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
			void queryClient.invalidateQueries({ queryKey: addressOptions.queryKey });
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
		...addressChange.confirm,
		onSuccess: async (data) => addressChanged(data, "confirmed"),
		onError: (error) => addressFailed("move", error),
	});
	const holdChangesMutation = useMutation({
		...addressChange.hold,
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

	const publicUsagePolicy = usePublicUsagePolicy(setChallenge);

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
						content: <RestoreBarrierCard {...restoreChanges} />,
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
						content: <InstanceAppsContainer />,
					},
					{
						id: "public-address",
						label: "Public address of this server",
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
						content: <OperatorStatementContainer onSignInNeeded={setChallenge} />,
					},
					{
						id: "public-usage",
						label: "Statistics",
						icon: <ChartColumn aria-hidden />,
						content: <InstancePublicUsageCard {...publicUsagePolicy} />,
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
