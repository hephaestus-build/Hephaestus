import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getRouteApi, useRouter } from "@tanstack/react-router";
import {
	getActivityBySourceOptions,
	getSourceActivitySummaryOptions,
	getUsersWithTeamsOptions,
	listHiddenContributorsQueryKey,
	updateActivityAutomationMutation,
} from "@/api/@tanstack/react-query.gen";
import {
	periodLabel,
	periodQuery,
	type ActivityPeriod,
	periodFromSearch,
	periodSearch,
	periodUtcDays,
	previousPeriodLabel,
} from "@/areas/work/activity/activity-period";

import { ActivityProvider } from "@/areas/work/activity/activity-grammar";

import { combineReadFailures, panelState } from "@/lib/panel-state";

import { activityPersonName } from "@/areas/work/activity/activity-people-rows";
import { useActivityFilters } from "./-use-activity-filters";
import { WorkLevels } from "./-WorkLevels";
import { WorkTablePart } from "./-WorkTablePart";

import { isVisibleReference } from "@/lib/item-reference";
import { entryLabel } from "@/lib/navigation-labels";
import { toast } from "@/lib/toast";

import { type Options, updatePublicActivityObjection } from "@/api/sdk.gen";
import type {
	ActivityPerson,
	ActivityTeam,
	UpdatePublicActivityObjectionData,
} from "@/api/types.gen";
import { ACTIVITY_CATEGORY_DEFS, activityCategory } from "@/areas/work/activity/activity-kind-defs";

import {
	openCategory,
	WORKSPACE_WORK_LEVEL_KINDS,
	type WorkSearch,
	workStack,
} from "@/areas/work/activity/activity-search";

import { HidePersonAction } from "@/areas/work/activity/HidePersonAction";
import { teamPaths } from "@/areas/work/activity/team-paths";
import { workLogTitle } from "@/areas/work/activity/work-log-markdown";
import { chartLevelId } from "@/areas/work/chart-level";
import {
	type ActivityScope,
	useActivityFacets,
	useActivityPeople,
	useActivityPerson,
	useMemberTimeline,
	useActivityWork,
	useWorkspaceSyncing,
} from "@/areas/work/hooks/use-activity";
import {
	countedRequestTypes,
	useMergeTimes,
	useOpenWorkCounts,
} from "@/areas/work/hooks/use-overview-counts";
import type { OverviewBlock } from "@/areas/work/overview/overview-order";
import {
	countsOfSources,
	groupsOfSources,
	overviewFromReads,
	sourcesOf,
} from "@/areas/work/overview/overview-reads";
import { WorkspaceActivityPage } from "@/areas/work/overview/WorkspaceActivityPage";
import { stackInSearch } from "@/components/patterns/details/drawer/detail-stack";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { Button } from "@/components/ui/button";
import { useActiveWorkspaceSlug } from "@/hooks/use-active-workspace";
import { useNow } from "@/hooks/use-now";
import { filedUnder, pathNumber, usePendingMutationIds } from "@/hooks/use-pending-mutation-ids";
import { itemLevel, listLevel, personLevel, placeLevel } from "@/integrations/levels/level-kinds";
import { WorkLevelLink } from "@/integrations/levels/WorkLevelLink";
import { useArtworks, workType } from "@/integrations/registry";
import { problemDetailOf } from "@/lib/problem-detail";
import { nonEmpty, useSearchState } from "@/lib/search-params";
import { capitalise } from "@/lib/text";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { useWorkspaceTools } from "@/lib/workspace-tools";
import { workspaceMembershipQueryOptions } from "@/runtime/auth/guard";
import {
	invalidateWorkspaceReads,
	resetWorkspaceReads,
} from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";

/** The reads that list an account among the people or the automation, or only the work of people. */
const ACTIVITY_READS = new Set([
	"getActivityPeople",
	"getActivityPerson",
	"getActivityWork",
	"getSourceActivity",
	"getSourceActivitySummary",
	"getOwnActivityBySource",
	"getActivityBySource",
	"getWorkCounts",
	"listWorkItems",
]);

/** Where an account's classification is filed while it saves; the workspace follows it. */
const AUTOMATION_MUTATION_KEY = ["activity-automation"] as const;

/**
 * One hide, or its Undo, with the person it is about as the level named them. The person is for
 * the screen only and never sent: the reply can arrive after the admin has opened someone else.
 */
interface VisibilityChange {
	request: Options<UpdatePublicActivityObjectionData>;
	subject: { login: string; name: string };
}

const HEADING_ID = "workspace-activity-heading";

/** What the Overview links to: each opens its level over the page. */
const OVERVIEW_LINKS = {
	listLink: (query: string) => <WorkLevelLink level={listLevel(query)} />,
	placeLink: (key: string) => <WorkLevelLink level={placeLevel(key)} />,
	personLink: (key: string) => <WorkLevelLink level={personLevel(key)} />,
	itemLink: (id: string, at?: string, type?: string) => (
		<WorkLevelLink level={itemLevel(id, type)} levelSearch={{ at }} />
	),
	chartLink: (chart: OverviewBlock, provider?: string) => (
		<WorkLevelLink level={listLevel(chartLevelId({ chart, provider, query: {} }))} />
	),
};

const Route = getRouteApi("/_authenticated/w/$workspaceSlug/work");

/** The sections are where the page starts. The address names what "Show all" of a section opened. */
function pageView(list: WorkSearch["list"]) {
	if (list === "people") {
		return "people";
	}
	return list === "timeline" || list === "open" ? "all-work" : "overview";
}

function workspaceList(search: WorkSearch) {
	const detailStack = workStack(search.detail, WORKSPACE_WORK_LEVEL_KINDS);
	const login = detailStack.find(({ kind }) => kind === "person")?.id;
	const view = search.list === "open" ? "timeline" : (search.list ?? "people");
	return {
		detailStack,
		login,
		category: openCategory(detailStack),
		view,
		peopleEnabled: view !== "timeline" || login !== undefined,
	} as const;
}

export function WorkspaceActivity() {
	const { workspaceSlug } = Route.useParams();
	const search = Route.useSearch();
	const setSearch = useSearchState();
	const queryClient = useQueryClient();
	const router = useRouter();
	const { workspaces } = useActiveWorkspaceSlug();
	const workspace = workspaces.find((candidate) => candidate.workspaceSlug === workspaceSlug);
	const { detailStack, login, category, peopleEnabled } = workspaceList(search);
	const { selection, grammar, provider, toolFilter } = useActivityFilters(workspace, search);
	const membership = useQuery(workspaceMembershipQueryOptions(workspaceSlug));
	const isAdmin = hasMinimumWorkspaceRole(membership.data?.role, "ADMIN");

	const period = periodFromSearch(search);
	const scope = { workspaceSlug, period, team: search.team, repo: selection.repo };
	const { people, facets, ready, syncing, groups, timeline, overviewReads } =
		useWorkspaceActivityReads(scope, selection, search, peopleEnabled, workspace?.displayName);
	// The types of the tools, with the tools' words for their statuses.
	const { tools } = useWorkspaceTools();
	const requestTypes =
		pageView(search.list) === "overview" ? countedRequestTypes({ tools, selection, search }) : [];
	const openWork = useOpenWorkCounts(workspaceSlug, requestTypes);
	const mergeTimes = useMergeTimes(
		workspaceSlug,
		requestTypes,
		periodUtcDays(period, new Date(useNow())),
	);
	// Each tool names its own counts, so the overview takes the words from the tools.
	const artwork = useArtworks(selection.choices.map((source) => source.provider));
	const workOverview = overviewFromReads({
		period: { label: periodLabel(period), previous: previousPeriodLabel(period) },
		people: ready,
		summary: countsOfSources(overviewReads?.summary.data, selection.otherSources),
		year: countsOfSources(overviewReads?.year.data, selection.otherSources),
		activityLabel: (tool, kind) => {
			const noun = artwork.get(tool)?.activity?.(kind)?.noun.many;
			return noun === undefined ? undefined : capitalise(noun);
		},
		sources: cardSources(groups, ready, provider),
		workType,
		openWork: openWork.openWork,
		flows: mergeTimes.flows,
	});
	const stackControls = useDetailStack();
	const candidates = ready ? [...ready.people, ...ready.automation] : [];
	// A login in a shared address can name people on different servers.
	const matches =
		login === undefined ? [] : candidates.filter((candidate) => candidate.person.login === login);
	const person = requestedPerson(matches);

	// A copy is headed by whose work it lists: the team, the workspace, or the person opened.
	// In the page's scope, so a person's level counts what their row counts.
	const personScope = { ...scope, userId: person?.person.id, enabled: person !== undefined };
	const personName = activityPersonName(person?.person);
	const overview = useActivityPerson(personScope);
	const workLog = useActivityWork({
		...personScope,
		copy: { title: workLogTitle(personName), people: false },
	});
	const categoryWorkLog = useActivityWork({
		...personScope,
		kinds: category ? ACTIVITY_CATEGORY_DEFS[category].kinds : undefined,
		copy: {
			title: workLogTitle(category && activityCategory(category, grammar).label, personName),
			people: false,
		},
		enabled: personScope.enabled && category !== undefined,
	});

	// Filed under this workspace, so a change keeps its own workspace and account when the admin
	// moves on, and each account here is busy only while a change of its own is out.
	const automationKey = [...AUTOMATION_MUTATION_KEY, workspaceSlug];
	const automation = useMutation({
		...filedUnder(automationKey, updateActivityAutomationMutation()),
		// Runs as the change is submitted, so the name is the account's as the page listed it then.
		onMutate: ({ path: { userId } }) => ({
			name: activityPersonName(
				candidates.find((candidate) => candidate.person.id === userId)?.person,
			),
		}),
		onSuccess: async (_data, { path, query }, subject) => {
			const { name } = subject;
			toast.success(
				query.treatAsAutomation ? `${name} is treated as automation` : `${name} counts as a person`,
				{ description: inWorkspace(path.workspaceSlug) },
			);
			await invalidateWorkspaceReads(queryClient, path.workspaceSlug, ACTIVITY_READS);
		},
		onError: (error, { path }, subject) =>
			toast.error(`We could not change how ${subject?.name ?? "this account"} counts`, {
				description: `${problemDetailOf(error)} ${inWorkspace(path.workspaceSlug)}`,
			}),
	});
	const automating = usePendingMutationIds(automationKey, (variables) =>
		pathNumber(variables, "userId"),
	);
	const automationPending = person !== undefined && automating.has(person.person.id);
	// A provider's bot account is automation whatever an admin says, so it has no action.
	const automationAction =
		isAdmin && person && person.kind !== "BOT" ? (
			<Button
				pending={automationPending}
				variant="outline"
				size="sm"
				focusableWhenDisabled
				onClick={() =>
					automation.mutate({
						path: { workspaceSlug, userId: person.person.id },
						query: { treatAsAutomation: person.kind === "PERSON" },
					})
				}
			>
				{automationLabel(person.kind, automationPending)}
			</Button>
		) : undefined;

	// Every outcome belongs to the workspace and person it was submitted for, not to the page the
	// admin is on when the reply arrives.
	const hiding = useMutation({
		mutationFn: async ({ request }: VisibilityChange) => {
			await updatePublicActivityObjection({ ...request, throwOnError: true });
		},
		onSuccess: async (_data, { request, subject }) => {
			const submitted = { path: { workspaceSlug: request.path.workspaceSlug } };
			const refresh = request.query.hidden ? resetWorkspaceReads : invalidateWorkspaceReads;
			await refresh(queryClient, submitted.path.workspaceSlug, MEMBER_VISIBILITY_READS);
			void queryClient.invalidateQueries({ queryKey: listHiddenContributorsQueryKey(submitted) });
			const description = inWorkspace(submitted.path.workspaceSlug);
			if (request.query.hidden) {
				// The person has left the list their level opened from. Read after the reads above, since
				// the admin may have moved on meanwhile: only that person's level, on this page, closes.
				if (showsPerson(submitted.path.workspaceSlug, subject.login)) {
					stackControls.close(0);
				}
				const id = toast.success(`${subject.name} is hidden from activity`, {
					description,
					duration: Number.POSITIVE_INFINITY,
					action: {
						label: "Undo",
						onAction: async () => {
							try {
								await hiding.mutateAsync({
									request: { ...request, query: { hidden: false } },
									subject,
								});
							} catch (error) {
								const title = `We could not show ${subject.name} in activity again`;
								const details = `${problemDetailOf(error)} ${description}`;
								if (!toast.update(id, { type: "error", title, description: details })) {
									toast.error(title, { description: details });
									return;
								}
								throw error;
							}
						},
					},
				});
			} else {
				toast.success(`${subject.name} is shown in activity again`, { description });
			}
		},
		onError: (error, { request, subject }) => {
			if (request.query.hidden) {
				toast.error(`We could not hide ${subject.name} from activity`, {
					description: `${problemDetailOf(error)} ${inWorkspace(request.path.workspaceSlug)}`,
				});
			}
		},
	});
	/** Whether the address shows this person's level on this page of that workspace right now. */
	const showsPerson = (submittedWorkspace: string, submittedLogin: string) =>
		router.state.matches.some(
			(match) =>
				match.routeId === Route.id &&
				match.params.workspaceSlug === submittedWorkspace &&
				match.search.view === "workspace" &&
				workStack(stackInSearch(match.search.detail), WORKSPACE_WORK_LEVEL_KINDS).some(
					({ kind, id }) => kind === "person" && id === submittedLogin,
				),
		);
	// Members are hidden and shown again under Members. This is for a person with no membership, who
	// has no account here to hide themselves with, so the members have to be known first. A provider's
	// bot and an account counted as automation never show on a page, so there is nothing to hide.
	const members = useQuery({
		...getUsersWithTeamsOptions({ path: { workspaceSlug } }),
		enabled: isAdmin && person?.kind === "PERSON",
	});
	const hideAction =
		isAdmin &&
		person?.kind === "PERSON" &&
		members.data?.some((member) => member.id === person.person.id) === false ? (
			<HidePersonAction
				name={personName}
				// Busy only for this person here: a change for someone else does not hold their action.
				pending={
					hiding.isPending &&
					hiding.variables.request.path.workspaceSlug === workspaceSlug &&
					hiding.variables.request.path.userId === person.person.id
				}
				onConfirm={() =>
					hiding.mutate({
						request: {
							path: { workspaceSlug, userId: person.person.id },
							query: { hidden: true },
						},
						subject: { login: person.person.login, name: personName },
					})
				}
			/>
		) : undefined;

	const setView = (patch: Partial<WorkSearch>) => {
		void setSearch((previous) => ({ ...previous, ...patch }), { state: true, replace: true });
	};

	return (
		<ActivityProvider value={provider}>
			<WorkspaceActivityPage
				toolFilter={toolFilter}
				groups={groups}
				overview={workOverview}
				overviewError={combineReadFailures([
					overviewReads?.summary,
					overviewReads?.year,
					...openWork.reads,
					...mergeTimes.reads,
				])}
				{...OVERVIEW_LINKS}
				itemsOnly={!selection.readCode}
				headingId={HEADING_ID}
				syncing={syncing}
				view={pageView(search.list)}
				table={<WorkTablePart workspaceSlug={workspaceSlug} />}
				period={period}
				onPeriodChange={(next: ActivityPeriod) => setView(periodSearch(next))}
				team={search.team}
				onTeamChange={(team) => setView({ team })}
				repo={search.repo ?? []}
				onRepoChange={(repo) => setView({ repo: nonEmpty(repo) })}
				byName={search.sort === "name"}
				onByNameChange={(byName) =>
					setView({ sort: byName ? "name" : "last-work", dir: undefined })
				}
				people={people}
				facets={selection.narrow(facets.data)}
				facetsError={facets.error}
				timeline={timeline}
			/>
			<WorkLevels
				workspaceSlug={workspaceSlug}
				kinds={WORKSPACE_WORK_LEVEL_KINDS}
				stack={detailStack}
				onClose={stackControls.close}
				removedFocusId={HEADING_ID}
				pageLabel={entryLabel("workspace-activity")}
				period={period}
				pageWorkLog={timeline}
				owner={{
					user: person?.person,
					// Only the people of this period say who is not among them.
					absent:
						people.status === "ready" &&
						!people.stale &&
						login !== undefined &&
						person === undefined &&
						(matches.length > 0 ? "unavailable" : true),
					// Without the people, nothing says whose activity the levels would read.
					overview: people.status === "error" ? people : overview,
					workLog: people.status === "error" ? people : workLog,
					categoryWorkLog: people.status === "error" ? people : categoryWorkLog,
					automationAction,
					hideAction,
				}}
			/>
		</ActivityProvider>
	);
}

function workspaceWorkTitle(
	team: string | undefined,
	teams: ActivityTeam[] | undefined,
	workspaceName: string | undefined,
): string {
	const teamName = teamPaths(teams ?? []).find(({ key }) => key === team)?.label;
	return workLogTitle(teamName ?? team ?? workspaceName ?? "Activity");
}

/** Which workspace a notification is about, since the admin may be looking at another one by then. */
function inWorkspace(workspaceSlug: string): string {
	return `In workspace ${workspaceSlug}.`;
}

function automationLabel(kind: ActivityPerson["kind"], pending: boolean): string {
	if (pending) {
		return "Saving…";
	}
	return kind === "AUTOMATION" ? "Count as a person" : "Treat as automation";
}

function requestedPerson(matches: readonly ActivityPerson[]) {
	return matches.length === 1 && isVisibleReference(matches[0]?.person.reference)
		? matches[0]
		: undefined;
}

type WorkspaceReads = ReturnType<typeof useWorkspaceActivityReads>;

/**
 * The people of each code tool, for its card. The read by connection exists only for all tools
 * together. One chosen tool has the people of the page.
 */
function cardSources(
	groups: WorkspaceReads["groups"],
	ready: WorkspaceReads["ready"],
	provider: string | undefined,
) {
	if (groups?.status === "ready") {
		return sourcesOf(groups.groups);
	}
	return provider !== undefined && ready !== undefined ? [{ provider, people: ready }] : undefined;
}

function useWorkspaceActivityReads(
	scope: ActivityScope,
	selection: ReturnType<typeof useActivityFilters>["selection"],
	search: WorkSearch,
	peopleEnabled: boolean,
	workspaceName?: string,
) {
	const { workspaceSlug, period } = scope;
	const readsOverview = selection.readOther && pageView(search.list) === "overview";
	const people = useActivityPeople({
		...scope,
		enabled: peopleEnabled && !selection.hideCodeFilters,
	});
	const facets = useActivityFacets(
		{ ...scope, enabled: peopleEnabled && !selection.hideCodeFilters },
		!selection.hasCode,
	);
	const ready = people.status === "ready" ? people.people : undefined;
	const syncing = useWorkspaceSyncing(workspaceSlug, ready?.people.length === 0);

	const grouped = selection.all && peopleEnabled && selection.readCode;
	const groupParams = { ...periodQuery(period), team: search.team };
	const groupedRead = useQuery({
		...getActivityBySourceOptions({
			path: { workspaceSlug },
			query: groupParams,
		}),
		enabled: grouped,
		gcTime: 0,
	});
	const summaryRead = useQuery({
		...getSourceActivitySummaryOptions({
			path: { workspaceSlug },
			query: { ...groupParams, own: false, source: selection.sourceKey },
		}),
		enabled: readsOverview,
		gcTime: 0,
	});
	// The calendar of each tool counts the last year, whatever period the page counts.
	const yearRead = useQuery({
		...getSourceActivitySummaryOptions({
			path: { workspaceSlug },
			query: { range: "1y", team: search.team, own: false, source: selection.sourceKey },
		}),
		enabled: readsOverview,
		gcTime: 0,
	});
	// The read of code work cannot combine connections under a team. With another tool in the
	// selection, the timeline comes from the read of all tools, which can.
	const listRefused =
		selection.all && selection.readCode && !selection.readOther && search.team !== undefined;
	const timelineRequest = {
		...scope,
		repo: selection.timelineRepo,
		workspace: true,
		enabled: selection.readCode && !listRefused,
		copy: {
			title: workspaceWorkTitle(search.team, selection.narrow(facets.data)?.teams, workspaceName),
			people: true,
		},
	} as const;
	const timeline = useMemberTimeline(
		timelineRequest,
		selection.readOther,
		selection.sourceKey,
		true,
	);
	return {
		people,
		facets,
		ready,
		syncing,
		timeline: listRefused ? undefined : timeline,
		groups: grouped
			? panelState(groupedRead, (groups) => ({
					status: "ready" as const,
					groups: groupsOfSources(groups, selection.codeSources),
				}))
			: undefined,
		// A read that is off keeps its last answer, so a source that left the workspace would stay on the page.
		overviewReads: readsOverview ? { summary: summaryRead, year: yearRead } : undefined,
	};
}
