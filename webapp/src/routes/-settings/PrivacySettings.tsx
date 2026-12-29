import { useIsMutating, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	getConsentStatusOptions,
	getConsentStatusQueryKey,
	getProductFeedbackSharingOptions,
	getProductFeedbackSharingQueryKey,
	getPublicActivityChoiceOptions,
	getPublicActivityChoiceQueryKey,
	updateProductFeedbackSharingMutation,
	updatePublicActivityChoiceMutation,
	updateResearchConsentMutation,
} from "@/api/@tanstack/react-query.gen";
import { WORDING_VERSION } from "@/areas/accounts/auth/consent-wording-version";
import { useOperatorStatement } from "@/areas/accounts/hooks/use-operator-statement";
import { OperatorStatementSection } from "@/areas/accounts/settings/OperatorStatementSection";
import {
	hasProductFeedbackSharing,
	ProductFeedbackSharingSetting,
	type ProductFeedbackSharingSettingProps,
} from "@/areas/accounts/settings/ProductFeedbackSharingSetting";
import {
	PublicActivitySetting,
	type PublicActivitySettingProps,
} from "@/areas/accounts/settings/PublicActivitySetting";
import { ResearchSetting } from "@/areas/accounts/settings/ResearchSetting";
import { SettingsGroup } from "@/areas/accounts/settings/SettingsGroup";
import { SlackPreferencesSection } from "@/areas/accounts/settings/SlackPreferencesSection";
import { announcePublicActivityChoice } from "@/areas/workspaces/lib/public-activity-choice";
import { filedUnder } from "@/hooks/use-pending-mutation-ids";
import { queryLoadState, readRetry } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { rememberConsent } from "@/runtime/auth/guard";
import { refreshPublicActivity } from "@/runtime/tanstack-query/refresh-public-activity";

import type { SettingsPaneProps } from "./settings-pane";
import { useSlackPreferences } from "./use-slack-preferences";

const SHARING_SAVE_KEY = ["updateProductFeedbackSharing"];

export function PrivacySettings({
	returnTo,
	hasSlack,
	hasResearch,
}: SettingsPaneProps & {
	/** This server connects Slack, or this account is connected to it. */
	hasSlack: boolean;
	/** This server runs research, and the person has answered its question. */
	hasResearch: boolean;
}) {
	const queryClient = useQueryClient();
	const consentQuery = useQuery(getConsentStatusOptions({}));
	const accountConsent = consentQuery.data;
	const operatorStatement = useOperatorStatement();
	const researchConsentMutation = useMutation({
		...updateResearchConsentMutation(),
		onSuccess: (status) => {
			rememberConsent(queryClient, status);
		},
		onError: (error) => {
			// The refusal may be the notice moving on — a renamed research organisation, or setup owed
			// again. Re-read it so the control reflects what this instance is now asking.
			void queryClient.invalidateQueries({ queryKey: getConsentStatusQueryKey({}) });
			// A retry cannot succeed while this page still shows words the server has replaced.
			toast.error(
				problemStatusOf(error) === 409
					? "Hephaestus was updated while this page was open. Reload the page, then try again."
					: "We could not update your research participation. Try again.",
			);
		},
	});

	// Echo the wording and organisation this page rendered: a settings tab left open across a new
	// release or a change of research organisation would otherwise record a decision about words the
	// reader never saw. The server refuses the mismatch.
	const handleResearchToggle = (checked: boolean) =>
		researchConsentMutation.mutate({
			body: {
				granted: checked,
				noticeVersion: WORDING_VERSION,
				researchOrganization: accountConsent?.researchOrganization,
			},
		});

	const publicActivityQuery = useQuery(getPublicActivityChoiceOptions({}));
	const publicActivityMutation = useMutation({
		...updatePublicActivityChoiceMutation(),
		onSuccess: (data) => {
			queryClient.setQueryData(getPublicActivityChoiceQueryKey({}), data);
			void refreshPublicActivity(queryClient);
			announcePublicActivityChoice(data.visible);
		},
		onError: () => {
			toast.error("We could not save your choice. Try again.");
		},
		onSettled: () => {
			void queryClient.invalidateQueries({ queryKey: getPublicActivityChoiceQueryKey({}) });
		},
	});

	let publicActivityState: PublicActivitySettingProps["state"] = { status: "loading" };
	if (publicActivityQuery.isError) {
		publicActivityState = {
			status: "error",
			error: publicActivityQuery.error,
			...readRetry(publicActivityQuery),
		};
	} else if (publicActivityQuery.data !== undefined) {
		publicActivityState = {
			status: "ready",
			visible: publicActivityQuery.data.visible,
			pending: publicActivityMutation.isPending,
			onVisibleChange: (visible) => publicActivityMutation.mutate({ body: { visible } }),
		};
	}

	const sharingQuery = useQuery(getProductFeedbackSharingOptions());
	const sharingMutation = useMutation({
		...filedUnder(SHARING_SAVE_KEY, updateProductFeedbackSharingMutation()),
		onSuccess: (data) => {
			queryClient.setQueryData(getProductFeedbackSharingQueryKey(), data);
		},
		onError: () => {
			toast.error("We could not save your choice. Try again.");
		},
		onSettled: () => {
			// Also stops a read that started before the save and still carries the old answer.
			void queryClient.invalidateQueries({ queryKey: getProductFeedbackSharingQueryKey() });
		},
	});
	// Each switch sends both choices, so both stay locked when the reader leaves during a save and returns.
	const savingSharing = useIsMutating({ mutationKey: SHARING_SAVE_KEY }) > 0;
	let productFeedbackSharingState: ProductFeedbackSharingSettingProps["state"] = {
		status: "loading",
	};
	if (sharingQuery.isError) {
		productFeedbackSharingState = {
			status: "error",
			error: sharingQuery.error,
			...readRetry(sharingQuery),
		};
	} else if (sharingQuery.data !== undefined) {
		productFeedbackSharingState = {
			status: "ready",
			sharing: sharingQuery.data,
			pending: savingSharing,
			onChange: (body) => sharingMutation.mutate({ body }),
		};
	}

	return (
		<>
			<SettingsGroup title="What everyone can see">
				<PublicActivitySetting state={publicActivityState} />
				{hasProductFeedbackSharing(productFeedbackSharingState) && (
					<ProductFeedbackSharingSetting state={productFeedbackSharingState} />
				)}
			</SettingsGroup>
			{hasSlack && <SlackSettings returnTo={returnTo} />}
			{hasResearch && (
				<ResearchSetting
					organization={accountConsent?.researchOrganization ?? ""}
					participateInResearch={accountConsent?.participateInResearch ?? false}
					onToggleResearch={handleResearchToggle}
					state={queryLoadState(consentQuery)}
					pending={researchConsentMutation.isPending}
				/>
			)}
			<OperatorStatementSection {...operatorStatement} />
		</>
	);
}

function SlackSettings({ returnTo }: SettingsPaneProps) {
	return <SlackPreferencesSection {...useSlackPreferences(returnTo)} />;
}
