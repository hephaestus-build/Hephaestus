import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useState } from "react";

import {
	confirmPersonalAiScopeMutation,
	getAccountAiChoiceQueryKey,
	getPersonalAiReadinessOptions,
	getPersonalAiReadinessQueryKey,
	withdrawPersonalAiScopeMutation,
} from "@/api/@tanstack/react-query.gen";
import type { AccountAiChoice, PersonalAiReadiness } from "@/api/types.gen";
import {
	PERSONAL_USE_TEXT_VERSION,
	type PersonalUseControlProps,
} from "@/areas/accounts/settings/PersonalUseControl";
import {
	problemDetailOf,
	problemStatusOf,
	type StepUpChallenge,
	stepUpChallengeOf,
} from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

/**
 * Whether the person's AI choice also covers the questions they ask outside a workspace, and the
 * one control that turns it the other way. Confirming asks for a recent sign-in; withdrawing does
 * not, because it only narrows what the choice covers. Confirming names the AI choice and the text
 * version the screen shows, so a choice changed elsewhere in between, or a text of an older release,
 * confirms nothing. `control` is absent until the
 * readiness and the choice are read.
 */
export function usePersonalAiScope(saved: AccountAiChoice | undefined): {
	control: PersonalUseControlProps | undefined;
	challenge: StepUpChallenge | undefined;
	closeChallenge: () => void;
} {
	const queryClient = useQueryClient();
	const aiChoice = saved?.choice;
	const readiness = useQuery(getPersonalAiReadinessOptions({}));
	const [challenge, setChallenge] = useState<StepUpChallenge | undefined>(undefined);
	const show = (data: PersonalAiReadiness) => {
		queryClient.setQueryData(getPersonalAiReadinessQueryKey({}), data);
	};
	const reread = () => {
		void queryClient.invalidateQueries({ queryKey: getPersonalAiReadinessQueryKey({}) });
	};
	const confirm = useMutation({
		...confirmPersonalAiScopeMutation(),
		onSuccess: show,
		onError: (error) => {
			const stepUp = stepUpChallengeOf(error);
			if (stepUp) {
				setChallenge(stepUp);
				return;
			}
			// The choice changed since the screen showed it, or none is stored: nothing was confirmed.
			// The page reads both again, so the person confirms what they now see.
			if (problemStatusOf(error) === 409) {
				void queryClient.invalidateQueries({ queryKey: getAccountAiChoiceQueryKey({}) });
				reread();
				toast.error(
					problemDetailOf(
						error,
						"Your AI choice changed since you saw it. Check it, then confirm again.",
					),
				);
				return;
			}
			toast.error(problemDetailOf(error, "We could not save this. Try again."));
		},
	});
	const withdraw = useMutation({
		...withdrawPersonalAiScopeMutation(),
		onSuccess: show,
		onError: (error) => {
			// A refused withdraw can still have cleared the scope, so the readiness is read again.
			reread();
			toast.error(problemDetailOf(error, "We could not save this. Try again."));
		},
	});
	return {
		control:
			readiness.data === undefined || aiChoice == null
				? undefined
				: {
						readiness: readiness.data.readiness,
						onConfirm: () =>
							confirm.mutate({ body: { aiChoice, textVersion: PERSONAL_USE_TEXT_VERSION } }),
						onWithdraw: () => withdraw.mutate({}),
						pending: confirm.isPending || withdraw.isPending,
					},
		challenge,
		closeChallenge: () => setChallenge(undefined),
	};
}
