import { useIsMutating, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
	getConsentStatusOptions,
	getConsentStatusQueryKey,
	getProductFeedbackSharingOptions,
	getProductFeedbackSharingQueryKey,
	updateProductFeedbackSharingMutation,
	updateResearchConsentMutation,
} from "@/api/@tanstack/react-query.gen";
import type { ProductFeedbackSharingSettingProps } from "@/areas/accounts/account/settings/ProductFeedbackSharingSetting";
import { useOperatorStatement } from "@/areas/accounts/privacy/hooks/use-operator-statement";
import { WORDING_VERSION } from "@/areas/accounts/signin/consent-wording-version";
import { filedUnder } from "@/lib/hooks/use-pending-mutation-ids";
import { queryLoadState, readRetry } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { rememberConsent } from "@/runtime/auth/guard";

const SHARING_SAVE_KEY = ["updateProductFeedbackSharing"];
export function usePrivacySettings() {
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

	return {
		operatorStatement,
		productFeedbackSharingState,
		research: {
			organization: accountConsent?.researchOrganization ?? "",
			participateInResearch: accountConsent?.participateInResearch ?? false,
			onToggleResearch: handleResearchToggle,
			state: queryLoadState(consentQuery),
			pending: researchConsentMutation.isPending,
		},
	};
}
