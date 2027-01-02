import { useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { readRetry } from "@/lib/panel-state";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { memberOnboardingGateOptions } from "@/app/access/workspace-gate";
import type { MemberAiChoice } from "@/domain/accounts/member-ai-choice";
import { useMemberSetup } from "@/modules/organizations/membership/onboarding/use-member-setup";
import { workspaceReturnTo } from "@/modules/organizations/membership/onboarding/workspace-return-to";
import {
	type WorkspaceOnboardingPageProps,
	WorkspaceOnboardingPage,
} from "@/modules/organizations/membership/onboarding/WorkspaceOnboardingPage";
import { openRequiredLinks } from "@/modules/organizations/membership/setup-link";
import { setupLinks } from "@/modules/organizations/membership/setup-links";
import { WorkspaceModelList } from "@/modules/organizations/membership/WorkspaceModelList";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { ownReviewReadinessQueryScope } from "@/modules/reviews/history/use-own-review-readiness";
import { useAuth } from "@/runtime/auth/AuthContext";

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

function OnboardingRoute() {
	const { workspaceSlug } = Route.useParams();
	const navigate = Route.useNavigate();
	const { returnTo, step } = Route.useSearch();
	const destination = workspaceReturnTo(returnTo, workspaceSlug);
	const queryClient = useQueryClient();
	const { linkAccount } = useAuth();
	const { query, submission, choose, dismiss } = useMemberSetup(workspaceSlug, {
		// Each workspace says whether a review of the reader's work waits for the choice.
		onChoiceChanged: () => {
			void queryClient.invalidateQueries({ queryKey: ownReviewReadinessQueryScope() });
		},
	});
	const leave = () => {
		void navigate({ href: destination, replace: true });
	};
	const retry = readRetry(query);
	const { data } = query;

	// Setup is done when nothing is owed, which the server reports as `needsSetup: false` right after
	// the answer is saved; there is no completion to record, so Continue simply leaves.
	const finish = (current: WorkspaceOnboarding) => {
		if (openRequiredLinks(setupLinks(current.links)).length > 0) {
			return;
		}
		leave();
	};
	const submit = (current: WorkspaceOnboarding, value: MemberAiChoice) => {
		if (value === current.aiChoice) {
			finish(current);
		} else {
			choose(value, finish);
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
			choose(draft, redirect);
		} else {
			redirect();
		}
	};

	let state: WorkspaceOnboardingPageProps["state"];
	if (data !== undefined) {
		state = {
			status: "ready",
			data,
			links: setupLinks(data.links),
			renderModels: (permitted) => <WorkspaceModelList setup={data} choice={permitted} />,
			submission,
			refresh: query.isError ? { status: "error", error: query.error, ...retry } : undefined,
			onSubmit: (value) => submit(data, value),
			onLink: (registrationId, draft) => link(data, registrationId, draft),
			onLeave: () => (data.needsSetup ? dismiss(leave) : leave()),
		};
	} else if (query.isError) {
		state = { status: "error", error: query.error, ...retry, onLeave: leave };
	} else {
		state = { status: "loading" };
	}
	return (
		<WorkspaceOnboardingPage focus={step === "accounts" ? "accounts" : undefined} state={state} />
	);
}
