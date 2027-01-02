import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";

import {
	dismissMemberOnboardingMutation,
	updateAiChoiceMutation,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceOnboarding } from "@/api/types.gen";
import { AI_CHOICE_WORDING_VERSION, type MemberAiChoice } from "@/domain/accounts/member-ai-choice";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import {
	aiChoiceOptions,
	memberSetupOptions,
	memberSetupScope,
} from "@/modules/organizations/membership/member-setup-cache";
import type {
	OnboardingAction,
	OnboardingSubmission,
} from "@/modules/organizations/membership/onboarding/WorkspaceOnboardingPage";

interface Tracked {
	action: OnboardingAction;
	mutation: { isPending: boolean; isError: boolean; error: unknown; submittedAt: number };
}

/** The page shows one submission at a time: whichever mutation was fired last. */
function submissionOf(tracked: readonly [Tracked, ...Tracked[]]): OnboardingSubmission {
	let latest = tracked[0];
	for (const candidate of tracked) {
		if (candidate.mutation.submittedAt >= latest.mutation.submittedAt) {
			latest = candidate;
		}
	}
	if (latest.mutation.isPending) {
		return { status: "saving", action: latest.action };
	}
	// The answer is saved and only its recovery record waits, so the page shows it as saved.
	if (latest.mutation.isError && !isProblemType(latest.mutation.error, "journal-pending")) {
		return {
			status: "error",
			action: latest.action,
			message: problemDetailOf(latest.mutation.error),
		};
	}
	return { status: "idle" };
}

/**
 * What the reader still has to answer and read in a workspace, and the two ways to answer.
 *
 * Each `onSaved` runs only while the page that asked for it is open: a save that finishes after the
 * reader has moved to another workspace cannot navigate them from there. A failure is in `submission`.
 */
export function useMemberSetup(
	workspaceSlug: string,
	{ onChoiceChanged }: { onChoiceChanged: () => void },
) {
	const queryClient = useQueryClient();
	const path = { workspaceSlug };
	const query = useQuery(memberSetupOptions(workspaceSlug));
	const updateCache = (data: WorkspaceOnboarding, variables: { path: { workspaceSlug: string } }) =>
		queryClient.setQueryData(memberSetupOptions(variables.path.workspaceSlug).queryKey, data);
	const choice = useMutation({
		...updateAiChoiceMutation(),
		onSuccess: (data, variables) => {
			updateCache(data, variables);
			// The answer is the account's: the settings and every other workspace's setup page read it.
			void queryClient.invalidateQueries({ queryKey: aiChoiceOptions().queryKey });
			// This workspace's entry was just set from the response; the others refetch when next shown.
			void queryClient.invalidateQueries({
				queryKey: memberSetupScope(),
				refetchType: "none",
			});
			onChoiceChanged();
		},
		onError: (error) => {
			// The response has no saved answer in this case, so every page reads it again.
			if (isProblemType(error, "journal-pending")) {
				void queryClient.invalidateQueries({ queryKey: aiChoiceOptions().queryKey });
				void queryClient.invalidateQueries({ queryKey: memberSetupScope() });
				onChoiceChanged();
			}
		},
	});
	const dismissal = useMutation({ ...dismissMemberOnboardingMutation(), onSuccess: updateCache });
	const submission = submissionOf([
		{ action: "save", mutation: choice },
		{ action: "continue", mutation: dismissal },
	]);
	return {
		query,
		submission,
		choose: (value: MemberAiChoice, onSaved: (saved: WorkspaceOnboarding) => void) =>
			choice.mutate(
				{ path, body: { choice: value, wordingVersion: AI_CHOICE_WORDING_VERSION } },
				{ onSuccess: onSaved },
			),
		dismiss: (onSaved: () => void) => dismissal.mutate({ path }, { onSuccess: onSaved }),
	};
}
