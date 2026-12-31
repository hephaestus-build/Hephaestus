import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, useLocation } from "@tanstack/react-router";
import { GET_STARTED_ID } from "@/lib/get-started-id";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { readRetry } from "@/lib/panel-state";

import {
	dismissMemberOnboardingMutation,
	getAccountAiChoiceQueryKey,
	getMemberOnboardingOptions,
	getMemberOnboardingQueryKey,
	updateAiChoiceMutation,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspaceOnboarding } from "@/api/types.gen";
import { practiceProfileOverviewQueryScope } from "@/areas/mentoring/hooks/practice-profile-overview-scope";
import { useGetStartedHidden } from "@/areas/workspaces/hooks/use-get-started-hidden";
import { useGetStartedState } from "@/areas/workspaces/hooks/use-get-started-state";
import { memberOnboardingQueryScope } from "@/areas/workspaces/hooks/use-member-onboarding";
import { openRequiredLinks } from "@/areas/workspaces/lib/onboarding-links";
import { workspaceReturnTo } from "@/areas/workspaces/lib/workspace-return-to";
import type { GetStartedState } from "@/areas/workspaces/onboarding/GetStartedList";
import { GetStartedPageSection } from "@/areas/workspaces/onboarding/GetStartedPageSection";
import {
	type OnboardingAction,
	type OnboardingSubmission,
	type WorkspaceOnboardingPageProps,
	WorkspaceOnboardingPage,
} from "@/areas/workspaces/onboarding/WorkspaceOnboardingPage";
import {
	AI_CHOICE_WORDING_VERSION,
	type MemberAiChoice,
} from "@/components/practice-vocabulary/data-handling-defs";
import { pageHead } from "@/lib/page-title";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { useAuth } from "@/runtime/auth/AuthContext";
import { memberOnboardingGateOptions } from "@/runtime/auth/guard";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/onboarding")({
	head: pageHead(PAGE_LABELS["ai-choice"]),
	validateSearch: (search): { returnTo?: string; step?: "accounts" } => ({
		returnTo: typeof search.returnTo === "string" ? search.returnTo : undefined,
		step: search.step === "accounts" ? "accounts" : undefined,
	}),
	// While setup is owed, the page stands alone, as the consent page does: every page behind the app's
	// links would send the member straight back here. Once setup is done, it is a page of the app.
	beforeLoad: async ({ context, params }) => {
		const onboarding = await context.queryClient
			.query(memberOnboardingGateOptions(params.workspaceSlug))
			.catch(() => undefined);
		return { setupOwed: onboarding?.needsSetup === true };
	},
	remountDeps: ({ params }) => params.workspaceSlug,
	component: OnboardingRoute,
});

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

function OnboardingRoute() {
	const { workspaceSlug } = Route.useParams();
	const navigate = Route.useNavigate();
	const { returnTo, step } = Route.useSearch();
	const destination = workspaceReturnTo(returnTo, workspaceSlug, "onboarding");
	const queryClient = useQueryClient();
	const { linkAccount } = useAuth();
	const path = { workspaceSlug };
	const query = useQuery(getMemberOnboardingOptions({ path }));
	const updateCache = (data: WorkspaceOnboarding, variables: { path: { workspaceSlug: string } }) =>
		queryClient.setQueryData(getMemberOnboardingQueryKey({ path: variables.path }), data);
	const leave = () => {
		void navigate({ href: destination, replace: true });
	};
	const retry = readRetry(query);
	const choice = useMutation({
		...updateAiChoiceMutation(),
		onSuccess: (data, variables) => {
			updateCache(data, variables);
			// The answer is the account's: the settings and every other workspace's setup page read it.
			void queryClient.invalidateQueries({ queryKey: getAccountAiChoiceQueryKey({}) });
			// This workspace's entry was just set from the response; the others refetch when next shown.
			void queryClient.invalidateQueries({
				queryKey: memberOnboardingQueryScope(),
				refetchType: "none",
			});
			// Each workspace's overview says whether a review waits for the choice, and Get started reads it.
			void queryClient.invalidateQueries({ queryKey: practiceProfileOverviewQueryScope() });
		},
		onError: (error) => {
			// The response has no saved answer in this case, so every page reads it again.
			if (isProblemType(error, "journal-pending")) {
				void queryClient.invalidateQueries({ queryKey: getAccountAiChoiceQueryKey({}) });
				void queryClient.invalidateQueries({ queryKey: memberOnboardingQueryScope() });
				void queryClient.invalidateQueries({ queryKey: practiceProfileOverviewQueryScope() });
			}
		},
	});
	const dismissal = useMutation({ ...dismissMemberOnboardingMutation(), onSuccess: updateCache });
	const submission = submissionOf([
		{ action: "save", mutation: choice },
		{ action: "continue", mutation: dismissal },
	]);
	const { data } = query;

	// Every step after a write is a `mutate` callback rather than an awaited promise: those callbacks
	// are dropped once this route unmounts, so a save that finishes after the reader has moved to
	// another workspace cannot navigate them or redirect them from there. A failure stays in the
	// mutation's own state, which is what the page reads.
	//
	// Setup is done when nothing is owed, which the server reports as `needsSetup: false` right after
	// the answer is saved; there is no completion to record, so Continue simply leaves.
	const finish = (current: WorkspaceOnboarding) => {
		if (openRequiredLinks(current.links).length > 0) {
			return;
		}
		leave();
	};
	const submit = (current: WorkspaceOnboarding, value: MemberAiChoice) => {
		if (value === current.aiChoice) {
			finish(current);
		} else {
			choice.mutate(
				{ path, body: { choice: value, wordingVersion: AI_CHOICE_WORDING_VERSION } },
				{ onSuccess: finish },
			);
		}
	};
	const link = (
		current: WorkspaceOnboarding,
		registrationId: string,
		draft: MemberAiChoice | undefined,
	) => {
		const redirect = () =>
			linkAccount(
				registrationId,
				`/w/${encodeURIComponent(workspaceSlug)}/onboarding?${new URLSearchParams({ returnTo: destination, step: "accounts" })}`,
			);
		if (draft && draft !== current.aiChoice) {
			choice.mutate(
				{ path, body: { choice: draft, wordingVersion: AI_CHOICE_WORDING_VERSION } },
				{ onSuccess: redirect },
			);
		} else {
			redirect();
		}
	};

	let state: WorkspaceOnboardingPageProps["state"];
	if (data !== undefined) {
		state = {
			status: "ready",
			data,
			submission,
			refresh: query.isError ? { status: "error", error: query.error, ...retry } : undefined,
			onSubmit: (value) => submit(data, value),
			onLink: (registrationId, draft) => link(data, registrationId, draft),
			onLeave: () => (data.needsSetup ? dismissal.mutate({ path }, { onSuccess: leave }) : leave()),
		};
	} else if (query.isError) {
		state = { status: "error", error: query.error, ...retry, onLeave: leave };
	} else {
		state = { status: "loading" };
	}
	return (
		<>
			<WorkspaceOnboardingPage focus={step === "accounts" ? "accounts" : undefined} state={state} />
			{/* Setup comes first, in its own flow; the rest of Get started follows once nothing is owed. */}
			{data !== undefined && !data.needsSetup && (
				<GetStartedSection workspaceSlug={workspaceSlug} hidden={data.getStartedHidden} />
			)}
		</>
	);
}

/**
 * The rest of Get started on this page: the first review, for an admin the workspace's setup, and the
 * ways to learn, from the same model as the card in the sidebar. The AI choice and the accounts are this
 * page's own form above, so their rows are not repeated here. A reader who hid the card shows it again here.
 */
function GetStartedSection({ workspaceSlug, hidden }: { workspaceSlug: string; hidden: boolean }) {
	const { show } = useGetStartedHidden(workspaceSlug);
	const state = useGetStartedState(workspaceSlug, `/w/${workspaceSlug}/onboarding`);
	const asked = useLocation({ select: (location) => location.hash === GET_STARTED_ID });
	const rest: GetStartedState =
		state.status === "ready"
			? {
					...state,
					setup: state.setup.filter(
						(row) => row.id !== "ai-choice" && !row.id.startsWith("account:"),
					),
				}
			: state;
	return <GetStartedPageSection asked={asked} state={rest} hidden={hidden} onShow={show} />;
}
