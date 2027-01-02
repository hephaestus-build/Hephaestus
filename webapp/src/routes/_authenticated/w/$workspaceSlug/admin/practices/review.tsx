import { noop, useInfiniteQuery, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute } from "@tanstack/react-router";

import type { AccountRef } from "@/api/types.gen";
import { refText } from "@/domain/items/ladder";
import { RefGroup } from "@/domain/items/RefGroup";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { isVisibleReference } from "@/domain/navigation/reference-visibility";
import { accountName } from "@/domain/people/account-name";
import { readRetry } from "@/lib/panel-state";
import { useSearchState } from "@/lib/search-params";
import { useModelBindings } from "@/modules/ai/models/assignments/use-model-bindings";
import { workspaceSetup } from "@/modules/context/queries/setup/setup-cache";
import { useUpdateWorkspaceFeatures } from "@/modules/organizations/workspaces/use-update-workspace-features";
import {
	memberPagesOptions,
	workspaceDetailsOptions,
} from "@/modules/organizations/workspaces/workspace-cache";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { ReviewTabs } from "@/modules/reviews/history/lists/ReviewTabs";
import { useReviewTabCounts } from "@/modules/reviews/history/lists/use-review-tab-counts";
import { useReviewedRepositories } from "@/modules/reviews/history/use-reviewed-repositories";
import { DEFAULT_REVIEW_SECTION } from "@/modules/reviews/requests/review-settings-address";
import { AutomatedReviewContainer } from "@/modules/reviews/triggers/AutomatedReviewContainer";
import { PastWorkContainer } from "@/modules/reviews/triggers/PastWorkContainer";
import { reviewSearchSchema } from "@/modules/reviews/triggers/review-sections";
import { reviewSettingsOptions } from "@/modules/reviews/triggers/review-settings-cache";
import { ReviewSettingsPage } from "@/modules/reviews/triggers/ReviewSettingsPage";
import type {
	PeopleScopeOptions,
	RepositoryScopeOptions,
} from "@/modules/reviews/triggers/WorkspacePracticeReviewScopeSettings";
import { loadedPages, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { useEveryPage } from "@/runtime/tanstack-query/use-every-page";
import { reviewModelOf, useReviewReadiness } from "./-use-review-readiness";

const NO_SCOPE = {};

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/practices/review")({
	head: workspaceAdminHead(PAGE_LABELS["review-settings"]),
	validateSearch: reviewSearchSchema,
	loaderDeps: ({ search }) => ({ section: search.section ?? DEFAULT_REVIEW_SECTION }),
	// The router scrolls to a link's heading once, on the first render, so the data that draws the
	// heading is in the cache by then. A failed read is left to the section's own error state.
	loader: async ({ context, params: { workspaceSlug }, deps: { section } }) => {
		if (section !== "automated-review") {
			return;
		}
		const read = { staleTime: "static", retry: false } as const;
		await Promise.all([
			context.queryClient.query({ ...reviewSettingsOptions(workspaceSlug), ...read }).catch(noop),
			context.queryClient.query({ ...workspaceDetailsOptions(workspaceSlug), ...read }).catch(noop),
		]);
	},
	remountDeps: ({ params }) => params.workspaceSlug,
	component: ReviewRoute,
});

const PICKER_PAGE_SIZE = 100;

function ReviewRoute() {
	const { workspaceSlug } = Route.useParams();
	const { section } = Route.useSearch();
	const setSearch = useSearchState();

	const readiness = useReviewReadiness(workspaceSlug, useModelBindings(workspaceSlug));
	const tabCounts = useReviewTabCounts(workspaceSlug, NO_SCOPE);

	return (
		<ReviewSettingsPage
			section={section ?? DEFAULT_REVIEW_SECTION}
			tabs={<ReviewTabs workspaceSlug={workspaceSlug} counts={tabCounts} />}
			onSectionChange={async (next) => {
				await setSearch((previous) => ({
					...previous,
					section: next === DEFAULT_REVIEW_SECTION ? undefined : next,
				}));
			}}
			readiness={readiness}
			workspaceSlug={workspaceSlug}
			sections={{
				"automated-review": <AutomatedReviewSection workspaceSlug={workspaceSlug} />,
				"past-work": <PastWorkContainer workspaceSlug={workspaceSlug} />,
			}}
		/>
	);
}

function accountOption(account: AccountRef) {
	const identities = account.identities
		.map(({ reference }) => reference)
		.filter((reference) => isVisibleReference(reference));
	const descriptions = identities.map((reference) =>
		refText(reference, "placed", undefined, identities),
	);
	if (account.status === "UNCLAIMED") {
		descriptions.push("not signed in yet");
	}
	return {
		value: account.id,
		label: accountName(account),
		description: descriptions.length === 0 ? undefined : descriptions.join(", "),
		descriptionContent:
			identities.length > 0 ? (
				<>
					<RefGroup items={identities} level="placed" interactive={false} />
					{account.status === "UNCLAIMED" && ", not signed in yet"}
				</>
			) : undefined,
	};
}

function AutomatedReviewSection({ workspaceSlug }: { workspaceSlug: string }) {
	const queryClient = useQueryClient();
	const bindingsQuery = useModelBindings(workspaceSlug);
	const model = reviewModelOf(bindingsQuery);
	const workspaceQuery = useQuery(workspaceDetailsOptions(workspaceSlug));
	const repositoryRows = useReviewedRepositories(workspaceSlug, PICKER_PAGE_SIZE);
	// A count of the chosen people needs all of a workspace's members.
	const membersQuery = useInfiniteQuery({
		...memberPagesOptions(workspaceSlug, { size: PICKER_PAGE_SIZE }),
		...offsetPageParams,
	});
	useEveryPage(membersQuery);
	const updateFeatures = useUpdateWorkspaceFeatures(workspaceSlug, {
		success: "Practice review settings updated",
		error: "We could not update practice review settings",
	});

	let repositoryOptions: RepositoryScopeOptions;
	if (repositoryRows.status === "ready") {
		const { status, rows, total, ...more } = repositoryRows;
		repositoryOptions = {
			status,
			options: rows,
			total,
			more,
		};
	} else {
		repositoryOptions = repositoryRows;
	}

	let peopleOptions: PeopleScopeOptions;
	// Error first: a failed later page keeps the earlier pages and still has a next page.
	if (membersQuery.isError) {
		peopleOptions = {
			status: "error",
			error: membersQuery.error,
			...readRetry(membersQuery),
		};
	} else if (membersQuery.isPending || membersQuery.hasNextPage) {
		peopleOptions = { status: "loading" };
	} else {
		peopleOptions = {
			status: "ready",
			options: loadedPages(membersQuery.data)
				.flatMap((page) => page.content)
				.filter((member) => member.eligibleForPracticeReview)
				.map((member) => accountOption(member.account)),
		};
	}

	return (
		<AutomatedReviewContainer
			workspaceSlug={workspaceSlug}
			workspace={workspaceQuery}
			onWorkspaceChange={(settings) =>
				updateFeatures.mutate({ path: { workspaceSlug }, body: settings })
			}
			workspaceChangePending={updateFeatures.isPending}
			model={model.status === "error" ? { ...model, ...readRetry(bindingsQuery) } : model}
			repositories={repositoryOptions}
			people={peopleOptions}
			onSettingsSettled={() => {
				// Review scope decides whether the setup summary still has an open step.
				void queryClient.invalidateQueries({
					queryKey: workspaceSetup(workspaceSlug).queryKey,
				});
			}}
		/>
	);
}
