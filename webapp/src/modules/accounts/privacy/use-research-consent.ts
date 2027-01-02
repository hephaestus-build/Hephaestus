import { useMutation, useQueryClient } from "@tanstack/react-query";
import {
	getConsentStatusQueryKey,
	updateResearchConsentMutation,
} from "@/api/@tanstack/react-query.gen";
import { queryLoadState } from "@/lib/panel-state";
import { problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { WORDING_VERSION } from "@/modules/accounts/privacy/consent-wording-version";
import { rememberConsent } from "./consent-cache";
import { useConsentStatus } from "./use-consent-status";

/** Whether the account takes part in research, and the switch that changes it. */
export function useResearchConsent() {
	const queryClient = useQueryClient();
	const consentQuery = useConsentStatus();
	const accountConsent = consentQuery.data;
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

	return {
		organization: accountConsent?.researchOrganization ?? "",
		participateInResearch: accountConsent?.participateInResearch ?? false,
		onToggleResearch: handleResearchToggle,
		state: queryLoadState(consentQuery),
		pending: researchConsentMutation.isPending,
	};
}
