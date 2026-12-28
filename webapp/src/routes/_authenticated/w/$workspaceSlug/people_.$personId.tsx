import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, Link, redirect } from "@tanstack/react-router";
import { EllipsisIcon } from "lucide-react";
import { z } from "zod";

import {
	getActivityFacetsOptions,
	getWorkspacePersonOptions,
	updateActivityAutomationMutation,
	updatePublicActivityObjectionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspacePerson } from "@/api/types.gen";
import { selectedActivityWeek } from "@/areas/work/activity/activity-buckets";
import {
	ACTIVITY_CATEGORIES,
	ACTIVITY_CATEGORY_DEFS,
} from "@/areas/work/activity/activity-kind-defs";
import { periodFromSearch, periodSearch } from "@/areas/work/activity/activity-period";
import {
	activityPeriodSearchSchema,
	activityWeekSearch,
	categoryLevel,
	parseActivityStack,
	SELF_ACTIVITY_LEVEL_KINDS,
} from "@/areas/work/activity/activity-search";
import { ActivityDetailDrawer } from "@/areas/work/activity/ActivityDetailDrawer";
import { ActivityPeriodPicker } from "@/areas/work/activity/ActivityPeriodPicker";
import { ActivityWeeklySummary } from "@/areas/work/activity/ActivityWeeklySummary";
import { HidePersonAction } from "@/areas/work/activity/HidePersonAction";
import {
	memberRepositoryState,
	PersonActivitySections,
} from "@/areas/work/activity/PersonActivitySections";
import { useActivityPerson, useActivityWork } from "@/areas/work/hooks/use-activity";
import { PersonPage } from "@/areas/workspaces/people/PersonPage";
import { detailSearch, detailStackSchema } from "@/components/patterns/details/drawer/detail-stack";
import { useDetailStack } from "@/components/patterns/details/drawer/use-detail-stack";
import { utcBucketLabel } from "@/components/patterns/metrics/time-buckets";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { pageHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { problemStatusOf, problemDetailOf } from "@/lib/problem-detail";
import { hasScmActivity, toScmProviderType } from "@/lib/provider/provider-terms";
import { multiValue } from "@/lib/search-params";
import { toast } from "@/lib/toast";
import { useAuth } from "@/runtime/auth/AuthContext";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people_/$personId")({
	head: pageHead("Person"),
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	validateSearch: activityPeriodSearchSchema.extend({
		...detailStackSchema(SELF_ACTIVITY_LEVEL_KINDS).shape,
		team: z.coerce.string().min(1).optional().catch(undefined),
		week: activityWeekSearch,
		repo: multiValue,
		returnTo: z.string().max(2048).optional().catch(undefined),
		category: z
			.enum(["all", ...ACTIVITY_CATEGORIES])
			.default("all")
			.catch("all"),
	}),
	loaderDeps: ({ search }) => search,
	loader: async ({ context, params, deps: search }) => {
		const { workspaceSlug, personId } = params;
		if (!personId.startsWith("scm-")) {
			return;
		}
		const person = await context.queryClient.query(getWorkspacePersonOptions({ path: params }));
		if (person.id !== personId) {
			throw redirect({
				to: "/w/$workspaceSlug/people/$personId",
				params: { workspaceSlug, personId: person.id },
				search,
				replace: true,
			});
		}
	},
	staticData: { workspaceAccess: { role: "MEMBER", instanceAdmin: true } },
	component: Person,
});

function Person() {
	const params = Route.useParams();
	const { workspaceSlug } = params;
	const options = getWorkspacePersonOptions({ path: params });
	const profile = useQuery(options);
	useQueryReadRefusal(options.queryKey, profile.isError, profile.error);
	const search = Route.useSearch();
	const navigate = Route.useNavigate();
	const period = periodFromSearch(search);
	const { chromeWorkspace, administrationWorkspace, isAdmin, role } = useWorkspaceAccess();
	const { getUserId } = useAuth();
	const provider = (chromeWorkspace ?? administrationWorkspace)?.providerType;
	const providerType = toScmProviderType(provider);
	const person = profile.isError ? undefined : profile.data;
	const ownProfile = person !== undefined && getUserId() === person.id;
	const userId = person?.workAuthorId ?? undefined;
	const category = search.category === "all" ? undefined : ACTIVITY_CATEGORY_DEFS[search.category];
	const stack = parseActivityStack(search.detail, SELF_ACTIVITY_LEVEL_KINDS);
	const detail = stack.at(-1)?.target;
	const drawer = useDetailStack();
	const scope = {
		workspaceSlug,
		period,
		userId,
		team: search.team,
		repo: search.repo,
		enabled: hasScmActivity(provider) && userId !== undefined && role !== undefined,
	};
	const scopeLabel = usePersonWorkScopeLabel(
		workspaceSlug,
		scope.enabled,
		search.team,
		search.repo,
	);
	const overview = useActivityPerson({ ...scope, comparePrevious: ownProfile });
	const selectedWeek = selectedActivityWeek(overview, search.week);
	const changeWeek = (week: string | undefined) => {
		void navigate({ search: (previous) => ({ ...previous, week }), resetScroll: false });
	};
	const copy = { title: person?.name ?? "Work", providerType, people: false };
	const work = useActivityWork({ ...scope, kinds: category?.kinds, copy });
	const weekWork = useActivityWork(
		{
			...scope,
			kinds: category?.kinds,
			copy,
			enabled: scope.enabled && selectedWeek !== undefined,
		},
		selectedWeek?.span,
	);
	const categoryWork = useActivityWork({
		...scope,
		kinds: detail?.kind === "activity" ? ACTIVITY_CATEGORY_DEFS[detail.category].kinds : undefined,
		enabled: scope.enabled && detail?.kind === "activity",
		copy,
	});
	const workMissing = work.status === "error" && problemStatusOf(work.error) === 404;
	const scopeMissing = workMissing && (search.team !== undefined || search.repo !== undefined);
	const unavailableScope = scopeMissing ? (
		<div className="space-y-2">
			<p className="text-sm text-muted-foreground">This work scope is unavailable.</p>
			<Button
				variant="outline"
				onClick={() => {
					void navigate({
						search: (previous) => ({ ...previous, team: undefined, repo: undefined }),
						replace: true,
						resetScroll: false,
					});
				}}
			>
				Reset work filters
			</Button>
		</div>
	) : undefined;
	const adminActions = usePersonActivityActions({ workspaceSlug, isAdmin, person, userId });

	return (
		<>
			<PersonPage
				workspaceSlug={workspaceSlug}
				backToWork={search.returnTo !== undefined}
				state={panelState(profile, (profilePerson) => ({
					status: "ready" as const,
					person: profilePerson,
				}))}
				own={ownProfile}
				adminActions={adminActions}
				workRestricted={role === undefined}
				work={
					unavailableScope ??
					(!scope.enabled || workMissing ? undefined : (
						<>
							{scopeLabel && <p className="text-sm text-muted-foreground">{scopeLabel}</p>}
							<PersonActivitySections
								level={3}
								period={period}
								summary={
									<ActivityWeeklySummary
										state={overview}
										week={{ day: search.week, onChange: changeWeek }}
										providerType={providerType}
										showContributions
									/>
								}
								repositories={memberRepositoryState(overview)}
								repositoryLink={(repo, selectedCategory) => (
									<Link
										to="/w/$workspaceSlug/people/$personId"
										params={params}
										search={{
											...search,
											repo: [repo],
											category: selectedCategory ?? "all",
											week: undefined,
											detail:
												selectedCategory === undefined
													? undefined
													: detailSearch(categoryLevel(selectedCategory)).detail,
										}}
										resetScroll={false}
									/>
								)}
								workLog={work}
								selectedWeek={
									selectedWeek && {
										label: `Work for ${utcBucketLabel(selectedWeek.start, "WEEK", selectedWeek.span)}`,
										workLog: weekWork,
										clear: (
											<Button size="sm" variant="outline" onClick={() => changeWeek(undefined)}>
												Clear week
											</Button>
										),
									}
								}
								providerType={providerType}
								subject={{ people: "one", login: person?.login ?? undefined }}
							/>
						</>
					))
				}
				workActions={
					scope.enabled ? (
						<div className="flex flex-wrap items-center gap-2">
							<Select
								value={search.category}
								items={[
									{ value: "all", label: "All work" },
									...ACTIVITY_CATEGORIES.map((value) => ({
										value,
										label: ACTIVITY_CATEGORY_DEFS[value].label(providerType),
									})),
								]}
								onValueChange={requireSelection((value) => {
									void navigate({
										search: (previous) => ({ ...previous, category: value }),
										replace: true,
										resetScroll: false,
									});
								})}
							>
								<SelectTrigger aria-label="Work category" size="sm">
									<SelectValue />
								</SelectTrigger>
								<SelectContent aria-label="Work categories" />
							</Select>
							<ActivityPeriodPicker
								period={period}
								updating={work.status === "ready" && work.stale}
								onPeriodChange={(next) => {
									void navigate({
										search: (previous) => ({ ...previous, ...periodSearch(next), week: undefined }),
										replace: true,
										resetScroll: false,
									});
								}}
							/>
						</div>
					) : undefined
				}
			/>
			<ActivityDetailDrawer
				stack={scope.enabled ? stack : []}
				onClose={drawer.close}
				pageLabel={person?.name ?? "Person"}
				providerType={providerType}
				period={period}
				owner={{ login: person?.login, overview, workLog: work, categoryWorkLog: categoryWork }}
			/>
		</>
	);
}

function usePersonWorkScopeLabel(
	workspaceSlug: string,
	enabled: boolean,
	team?: string,
	repo?: readonly string[],
) {
	const options = getActivityFacetsOptions({ path: { workspaceSlug } });
	const facets = useQuery({
		...options,
		enabled: enabled && (team !== undefined || repo !== undefined),
	});
	useQueryReadRefusal(options.queryKey, facets.isError, facets.error);
	if (facets.isError || facets.data === undefined) {
		return "";
	}
	const teamName = facets.data.teams.find(
		({ id, key }) => String(id) === team || key === team,
	)?.name;
	const repositories = facets.data.repositories
		.filter(({ key }) => repo?.includes(key) === true)
		.map(({ key }) => key);
	return [teamName, ...repositories].filter((label) => label !== undefined).join(" · ");
}

function usePersonActivityActions({
	workspaceSlug,
	person,
	userId,
	isAdmin,
}: {
	workspaceSlug: string;
	person: WorkspacePerson | undefined;
	userId: number | undefined;
	isAdmin: boolean;
}) {
	const queryClient = useQueryClient();
	const refresh = async (slug: string) =>
		invalidateWorkspaceReads(
			queryClient,
			slug,
			new Set([
				...MEMBER_VISIBILITY_READS,
				"getWorkspacePerson",
				"listWorkspacePeople",
				"listHiddenContributors",
			]),
		);
	const automation = useMutation({
		...updateActivityAutomationMutation(),
		onSuccess: async (_data, { path }) => refresh(path.workspaceSlug),
		onError: reportPersonError,
	});
	const visibility = useMutation({
		...updatePublicActivityObjectionMutation(),
		onSuccess: (_data, { path, query }) => {
			void refresh(path.workspaceSlug);
			toast.success(
				query.hidden ? "Hidden from workspace activity" : "Shown in workspace activity",
				{
					action: query.hidden
						? {
								label: "Undo",
								onAction: () => visibility.mutate({ path, query: { hidden: false } }),
							}
						: undefined,
				},
			);
		},
		onError: reportPersonError,
	});
	return isAdmin && userId !== undefined && person !== undefined && person.workKind !== "BOT" ? (
		<PersonActivityActions
			name={person.name}
			automation={person.workKind === "AUTOMATION"}
			pending={automation.isPending || visibility.isPending}
			mayHide={person.id.startsWith("scm-") && person.workKind === "PERSON"}
			onAutomation={() =>
				automation.mutate({
					path: { workspaceSlug, userId },
					query: { treatAsAutomation: person.workKind !== "AUTOMATION" },
				})
			}
			onHide={() => visibility.mutate({ path: { workspaceSlug, userId }, query: { hidden: true } })}
		/>
	) : undefined;
}

function PersonActivityActions({
	name,
	automation,
	pending,
	mayHide,
	onAutomation,
	onHide,
}: {
	name: string;
	automation: boolean;
	pending: boolean;
	mayHide: boolean;
	onAutomation: () => void;
	onHide: () => void;
}) {
	const menu = (showHide?: () => void) => (
		<DropdownMenu>
			<DropdownMenuTrigger
				render={
					<Button variant="ghost" size="icon-sm" pending={pending} aria-label="Person actions" />
				}
			>
				<EllipsisIcon />
			</DropdownMenuTrigger>
			<DropdownMenuContent align="end" className="w-60">
				<DropdownMenuItem className="flex-col items-start" onSelect={onAutomation}>
					<span>{automation ? "Count as a person" : "Treat as automation"}</span>
					<span className="text-xs text-muted-foreground">
						{automation
							? "Show this account with people in Work."
							: "Show this account under Automation in Work."}
					</span>
				</DropdownMenuItem>
				{showHide && <DropdownMenuItem onSelect={showHide}>Hide from activity</DropdownMenuItem>}
			</DropdownMenuContent>
		</DropdownMenu>
	);
	return mayHide ? (
		<HidePersonAction name={name} pending={pending} onConfirm={onHide} renderTrigger={menu} />
	) : (
		menu()
	);
}

function reportPersonError(error: unknown) {
	toast.error("We could not update this person", { description: problemDetailOf(error) });
}
