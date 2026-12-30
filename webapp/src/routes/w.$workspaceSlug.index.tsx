import { useQuery } from "@tanstack/react-query";
import {
	createFileRoute,
	redirect,
	notFound,
	useRouter,
	useRouterState,
} from "@tanstack/react-router";
import { z } from "zod";
import { ActivityProvider } from "@/areas/work/activity/activity-grammar";
import { activitySources } from "@/areas/work/activity/activity-source";
import { ActivityToolFilter } from "@/areas/work/activity/ActivityToolFilter";
import { isAvailableReference } from "@/lib/item-reference";

import { getPublicActivityOptions, listWorkspacesOptions } from "@/api/@tanstack/react-query.gen";
import type { PublicActivity } from "@/api/types.gen";
import { useLoginNavigation } from "@/areas/accounts/hooks/use-login-navigation";
import { publicPeopleRows } from "@/areas/work/activity/activity-people-rows";
import { periodFromSearch, periodQuery, periodSearch } from "@/areas/work/activity/activity-period";
import {
	parsePublicActivityStack,
	PUBLIC_ACTIVITY_SEARCH_DEFAULTS,
	type PublicActivitySearch,
	peopleDir,
	peopleOrder,
	publicActivitySearchSchema,
	PERIOD_SEARCH_KEYS,
} from "@/areas/work/activity/activity-search";
import type { PeopleOrder } from "@/areas/work/activity/ActivityPeopleTable";
import {
	publicCategoryKinds,
	type PublicPersonActivityState,
} from "@/areas/work/activity/public-person-activity";
import {
	PublicActivityPage,
	type PublicActivityPageProps,
} from "@/areas/work/activity/PublicActivityPage";
import { PublicActivityPageSkeleton } from "@/areas/work/activity/PublicActivityPageSkeleton";
import {
	usePublicPersonActivity,
	usePublicPersonWork,
} from "@/areas/work/hooks/use-public-person-activity";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { pageTitle } from "@/lib/page-title";
import { problemIsRetryable, problemStatusOf } from "@/lib/problem-detail";
import { carriedSearchParams, nonEmpty, useSearchState } from "@/lib/search-params";
import { useAuth } from "@/runtime/auth/AuthContext";
import { consentIsPending, resolveCurrentUser } from "@/runtime/auth/guard";

type PublicActivityLoad =
	| { status: "ready"; page: PublicActivity }
	| { status: "error"; error: unknown };

function publishedSources(page: PublicActivity, paths?: string[]) {
	return activitySources(
		page.repositories
			.filter(({ key }) => !paths || paths.includes(key))
			.map(({ reference }) => reference),
	);
}

function publicActivityOptions(
	slug: string,
	search: Pick<PublicActivitySearch, "range" | "from" | "to" | "repo">,
) {
	return getPublicActivityOptions({
		path: { slug },
		query: { ...periodQuery(periodFromSearch(search)), repo: search.repo },
	});
}

/**
 * The address of a workspace. Its members land on their home; everyone else sees the public activity
 * page where the workspace publishes one, and the sign-in page where it does not. The server gives
 * an unknown and a private workspace the same answer, so neither can be told from the other here.
 */
export const Route = createFileRoute("/w/$workspaceSlug/")({
	validateSearch: publicActivitySearchSchema.extend({
		personSource: z.string().min(1).max(256).optional(),
	}),
	search: {
		middlewares: carriedSearchParams<PublicActivitySearch>(
			PERIOD_SEARCH_KEYS,
			PUBLIC_ACTIVITY_SEARCH_DEFAULTS,
		),
	},
	beforeLoad: async ({ context, params, location, search }) => {
		const selectors = search.repo?.filter((key) => key.startsWith("source:")) ?? [];
		const personSource = search.detail === undefined ? undefined : search.personSource;
		if (personSource !== undefined && search.repo !== undefined) {
			throw notFound();
		}
		const source = personSource ?? selectors[0]?.slice("source:".length);
		if (selectors.length > 1 || source === "") {
			throw notFound();
		}
		// A refused session is a visitor. A server that cannot answer shows the error surface, so a
		// signed-in member is never shown the visitor's page during an outage.
		const user = await resolveCurrentUser(context.queryClient);
		if (!user) {
			return { signedIn: false, hasDetail: search.detail !== undefined, personSource };
		}
		if (await consentIsPending(context.queryClient)) {
			throw redirect({
				to: "/consent",
				search: { returnTo: location.href },
				mask: { to: location.pathname, search: location.search, hash: location.hash },
			});
		}
		const workspaces = await context.queryClient
			.query({ ...listWorkspacesOptions(), retry: false })
			.catch((error: unknown) => {
				if (source !== undefined) {
					throw error;
				}
				return null;
			});
		const member = workspaces?.find(({ workspaceSlug }) => workspaceSlug === params.workspaceSlug);
		// A workspace list that cannot be fetched is not proof of no access: the workspace gate under
		// these pages answers for it, as it does for every other address of the workspace.
		if (workspaces === null || member !== undefined) {
			if (source !== undefined) {
				const matches = (member?.activitySources ?? []).filter(
					(reference) =>
						isAvailableReference(reference) &&
						((reference.kind === "tool" && reference.id === source) ||
							(reference.origin.host !== undefined &&
								`public:${reference.origin.provider}:${reference.origin.host}` === source)),
				);
				const [connection] = matches;
				if (matches.length !== 1 || !isAvailableReference(connection)) {
					throw notFound();
				}
				throw redirect({
					to: "/w/$workspaceSlug/work",
					params,
					search: {
						...location.search,
						view: "workspace",
						source: connection.origin.sourceKey,
						repo: nonEmpty(search.repo?.filter((key) => !key.startsWith("source:")) ?? []),
					},
					replace: true,
				});
			}
			// Their practices where the workspace reviews them, and their work everywhere else.
			// Preserve the search parameters used by the app chrome.
			throw redirect({
				to:
					member?.practicesEnabled === true
						? "/w/$workspaceSlug/practices"
						: "/w/$workspaceSlug/work",
				params,
				search: { ...location.search, view: "yours" },
				replace: true,
			});
		}
		return { signedIn: true, hasDetail: search.detail !== undefined, personSource };
	},
	loaderDeps: ({ search: { range, from, to, repo } }) => ({ range, from, to, repo }),
	loader: {
		// Cached entry must finish its current read before its observer can retain that scope.
		staleReloadMode: "blocking",
		handler: async ({ context, params, deps, location }): Promise<PublicActivityLoad> => {
			const options = publicActivityOptions(params.workspaceSlug, deps);
			let page: PublicActivity;
			const read = async (repo: string[] | undefined) =>
				context.queryClient.query({
					...publicActivityOptions(params.workspaceSlug, { ...deps, repo }),
					retry: false,
				});
			const selector = deps.repo?.find((key) => key.startsWith("source:"));
			// Old shared links name a host. Only one published connection can claim that address.
			if (
				selector?.startsWith("source:public:") === true &&
				selector.slice("source:public:".length).includes(":")
			) {
				const catalog = await read(undefined).catch((error: unknown) => {
					if (problemStatusOf(error) === 404) {
						throw notFound();
					}
					throw error;
				});
				const matches = publishedSources(catalog).filter(
					({ provider, host }) =>
						host !== undefined && selector === `source:public:${provider}:${host}`,
				);
				const [match] = matches;
				if (matches.length !== 1 || !match) {
					throw notFound();
				}
				if (selector !== `source:${match.sourceKey}`) {
					throw redirect({
						to: "/w/$workspaceSlug",
						params,
						search: {
							...location.search,
							repo: deps.repo?.map((key) => (key === selector ? `source:${match.sourceKey}` : key)),
						},
						replace: true,
					});
				}
			}
			try {
				page = await read(deps.repo);
			} catch (error) {
				if (!problemIsRetryable(error)) {
					// A later network failure cannot restore figures from before an access refusal.
					await context.queryClient.resetQueries({ queryKey: options.queryKey, exact: true });
				}
				if (problemStatusOf(error) === 404) {
					// Dropping the source could reopen the same path or login on another server.
					if (
						selector !== undefined ||
						context.personSource !== undefined ||
						(deps.repo && context.hasDetail)
					) {
						throw notFound();
					}
					// A repository the workspace no longer lists is a 404 too. If the page reads without it,
					// the link was stale, not the workspace private.
					const fallback = deps.repo && (await read(undefined).catch(() => undefined));
					if (fallback) {
						if (publishedSources(fallback).length > 1) {
							throw notFound();
						}
						throw redirect({
							to: "/w/$workspaceSlug",
							params,
							search: { ...location.search, repo: undefined },
							replace: true,
						});
					}
					// A visitor signs in and comes back to this address, and a signed-in person reaches their own
					// workspace. Either way a private workspace answers as one that does not exist.
					if (context.signedIn) {
						throw redirect({
							to: "/w/$workspaceSlug/work",
							params,
							search: { ...location.search, view: "yours" },
							replace: true,
						});
					}
					throw redirect({ to: "/login", search: { returnTo: location.href } });
				}
				return { status: "error", error };
			}

			const choices = publishedSources(page);
			if (
				selector !== undefined &&
				!choices.some(({ sourceKey }) => selector === `source:${sourceKey}`)
			) {
				throw notFound();
			}
			if (
				context.personSource !== undefined &&
				!choices.some(({ sourceKey }) => sourceKey === context.personSource)
			) {
				throw notFound();
			}
			if (
				choices.length > 1 &&
				selector === undefined &&
				context.personSource === undefined &&
				(deps.repo ? publishedSources(page, deps.repo).length !== 1 : context.hasDetail)
			) {
				throw notFound();
			}
			return { status: "ready", page };
		},
	},
	// Nothing is indexed until the workspace says so, so a page that did not load stays out too.
	head: ({ loaderData }) => {
		const page = loaderData?.status === "ready" ? loaderData.page : undefined;
		return {
			meta: [
				{
					title: pageTitle(
						page === undefined ? "Public activity" : `${page.workspaceName} activity`,
					),
				},
				...(page?.allowSearchEngines === true ? [] : [{ name: "robots", content: "noindex" }]),
			],
		};
	},
	pendingComponent: PublicActivityPageSkeleton,
	component: PublicActivityRoute,
});

function publicFilters(page: PublicActivity | undefined, repo?: string[]) {
	const repositories = page?.repositories ?? [];
	const choices = page ? publishedSources(page) : [];
	const paths = repo?.filter((key) => !key.startsWith("source:")) ?? [];
	const selector = repo?.find((key) => key.startsWith("source:"));
	const selected =
		choices.length === 1
			? choices[0]
			: (choices.find((item) => selector === `source:${item.sourceKey}`) ??
				(page && paths.length > 0 ? publishedSources(page, paths)[0] : undefined));
	return {
		choices,
		paths,
		selector,
		selected,
		repositories:
			selected && choices.length > 1
				? repositories.filter(
						({ reference }) =>
							isAvailableReference(reference) && reference.origin.sourceKey === selected.sourceKey,
					)
				: repositories,
	};
}

function PublicActivityRoute() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const load = Route.useLoaderData();
	const router = useRouter();
	const setSearch = useSearchState();
	const openLogin = useLoginNavigation();
	// Retry runs the loader again, which holds the previous view until the new answer arrives.
	const updating = useRouterState({ select: (state) => state.isLoading });
	const { isAuthenticated } = useAuth();

	// The loader owns requests; this observer owns only the exact query's mounted lifecycle.
	const query = useQuery({ ...publicActivityOptions(workspaceSlug, search), enabled: false });
	const retained =
		load.status === "error" &&
		problemIsRetryable(load.error) &&
		(query.isRefetchError || query.isFetching) &&
		query.isFetchedAfterMount
			? query.data
			: undefined;
	const page = load.status === "ready" ? load.page : retained;
	const setView = (view: Partial<PublicActivitySearch>) => {
		void setSearch((previous) => ({ ...previous, ...view }), { replace: true });
	};
	const { choices, paths, selector, selected, repositories } = publicFilters(page, search.repo);
	const groups = choices.length > 1 && selected === undefined ? choices : [];
	const personSource = search.detail === undefined ? undefined : search.personSource;
	const personOrigin = choices.find(({ sourceKey }) => sourceKey === personSource);
	const detailStack = parsePublicActivityStack(search.detail);
	const stackControls = useDetailStack({
		levelParams: detailStack.length === 1 ? ["personSource"] : [],
	});
	const personEntry = detailStack.find(({ target }) => target.kind === "person");
	const login = personEntry?.target.kind === "person" ? personEntry.target.login : undefined;
	const categoryEntry = detailStack.find(({ target }) => target.kind === "activity");
	const category =
		categoryEntry?.target.kind === "activity" ? categoryEntry.target.category : undefined;
	const scope = {
		workspaceSlug,
		login,
		period: periodFromSearch(search),
		repo: personSource === undefined ? (search.repo ?? []) : [`source:${personSource}`],
		enabled:
			page !== undefined &&
			login !== undefined &&
			(groups.length === 0 || personOrigin !== undefined),
	};
	const person = usePublicPersonActivity(scope);
	const workLog = usePublicPersonWork(scope);
	const categoryWorkLog = usePublicPersonWork({
		...scope,
		enabled: scope.enabled && category !== undefined,
		kinds: category === undefined ? undefined : publicCategoryKinds(category),
	});
	const retry = () => {
		// A second press can arrive before the router state reaches the button.
		if (!router.state.isLoading) {
			void router.invalidate();
		}
	};
	// Without the page no person is read, so the page's failure and its Retry stand in the levels.
	const detailPerson: PublicPersonActivityState =
		page === undefined && load.status === "error"
			? {
					status: "error",
					error: load.error,
					onRetry: retry,
					pending: updating,
					seedAllowed: false,
				}
			: person;

	let people: PublicActivityPageProps["people"];
	if (page) {
		people = { status: "ready", people: publicPeopleRows(page), stale: false };
	} else {
		people = {
			status: "error",
			error: load.status === "error" ? load.error : undefined,
			onRetry: retry,
			pending: updating,
		};
	}

	// Members never reach this page: the guard sends them to their workspace home. A visitor has no
	// membership to answer the public activity notice with, so the page asks them nothing.
	return (
		<ActivityProvider value={personOrigin?.provider ?? selected?.provider}>
			<PublicActivityPage
				groups={groups}
				personSource={personSource}
				toolFilter={
					choices.length > 1 && (
						<ActivityToolFilter
							choices={choices}
							selected={selected}
							onChange={(source) =>
								setView({
									repo: source === undefined ? undefined : [`source:${source}`],
									detail: undefined,
								})
							}
						/>
					)
				}
				onReset={() => setView({ repo: undefined, detail: undefined })}
				filtered={choices.length > 1 && selected !== undefined}
				workspaceName={page?.workspaceName}
				viewer={
					isAuthenticated ? { status: "signed-in" } : { status: "signed-out", onSignIn: openLogin }
				}
				period={periodFromSearch(search)}
				onPeriodChange={(period) => setView(periodSearch(period))}
				order={peopleOrder(search.sort, search.dir)}
				onOrderChange={({ sort, desc }: PeopleOrder) =>
					setView({ sort, dir: peopleDir(sort, desc) })
				}
				repo={paths}
				onRepoChange={(repo) =>
					setView({
						repo: selector === undefined ? nonEmpty(repo) : [selector, ...repo],
					})
				}
				repositories={repositories}
				coverage={page?.coverage}
				updating={updating}
				refreshError={
					retained !== undefined && load.status === "error"
						? {
								error: load.error,
								onRetry: retry,
								pending: updating,
							}
						: undefined
				}
				detail={{
					stack: detailStack,
					onClose: stackControls.close,
				}}
				personActivity={{ person: detailPerson, workLog, categoryWorkLog }}
				people={people}
			/>
		</ActivityProvider>
	);
}
