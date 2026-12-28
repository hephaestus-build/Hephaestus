import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createFileRoute, redirect } from "@tanstack/react-router";

import {
	getWorkspacePersonOptions,
	updateActivityAutomationMutation,
	updatePublicActivityObjectionMutation,
} from "@/api/@tanstack/react-query.gen";
import { periodFromSearch, periodSearch } from "@/areas/work/activity/activity-period";
import { activityPeriodSearchSchema } from "@/areas/work/activity/activity-search";
import { ActivityPeriodPicker } from "@/areas/work/activity/ActivityPeriodPicker";
import { ActivityWorkLog } from "@/areas/work/activity/ActivityWorkLog";
import { HidePersonAction } from "@/areas/work/activity/HidePersonAction";
import { useActivityWork } from "@/areas/work/hooks/use-activity";
import { PersonPage } from "@/areas/workspaces/people/PersonPage";
import { Button } from "@/components/ui/button";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { pageHead } from "@/lib/page-title";
import { panelState } from "@/lib/panel-state";
import { problemStatusOf, problemDetailOf } from "@/lib/problem-detail";
import { toScmProviderType } from "@/lib/provider/provider-terms";
import { toast } from "@/lib/toast";
import { useAuth } from "@/runtime/auth/AuthContext";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people_/$personId")({
	head: pageHead("Person"),
	validateSearch: activityPeriodSearchSchema,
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
	const { workspaceSlug, personId } = params;
	const options = getWorkspacePersonOptions({ path: params });
	const profile = useQuery(options);
	useQueryReadRefusal(options.queryKey, profile.isError, profile.error);
	const search = Route.useSearch();
	const navigate = Route.useNavigate();
	const period = periodFromSearch(search);
	const { chromeWorkspace, administrationWorkspace, isAdmin } = useWorkspaceAccess();
	const { getUserId } = useAuth();
	const providerType = toScmProviderType(
		(chromeWorkspace ?? administrationWorkspace)?.providerType,
	);
	const person = profile.isError ? undefined : profile.data;
	const userId = person?.workAuthorId ?? undefined;
	const work = useActivityWork({
		workspaceSlug,
		period,
		userId,
		enabled: userId !== undefined,
		copy: { title: person?.name ?? "Work", providerType, people: false },
	});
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
	const adminActions =
		isAdmin && userId !== undefined && person?.workKind !== "BOT" ? (
			<div className="flex flex-wrap gap-2">
				<Button
					variant="outline"
					pending={automation.isPending}
					onClick={() =>
						automation.mutate({
							path: { workspaceSlug, userId },
							query: { treatAsAutomation: person?.workKind !== "AUTOMATION" },
						})
					}
				>
					{person?.workKind === "AUTOMATION" ? "Count as a person" : "Treat as automation"}
				</Button>
				{person?.id.startsWith("scm-") === true && person.workKind === "PERSON" && (
					<HidePersonAction
						name={person.name}
						pending={visibility.isPending}
						onConfirm={() =>
							visibility.mutate({ path: { workspaceSlug, userId }, query: { hidden: true } })
						}
					/>
				)}
			</div>
		) : undefined;
	return (
		<PersonPage
			workspaceSlug={workspaceSlug}
			state={panelState(profile, (profilePerson) => ({
				status: "ready" as const,
				person: profilePerson,
			}))}
			own={getUserId() === personId}
			adminActions={adminActions}
			work={
				userId === undefined ||
				(work.status === "error" && problemStatusOf(work.error) === 404) ? undefined : (
					<ActivityWorkLog
						state={work}
						providerType={providerType}
						subject={{ people: "one", login: person?.login ?? undefined }}
					/>
				)
			}
			workActions={
				userId === undefined ? undefined : (
					<ActivityPeriodPicker
						period={period}
						updating={work.status === "ready" && work.stale}
						onPeriodChange={(next) => {
							void navigate({
								search: (previous) => ({ ...previous, ...periodSearch(next) }),
								replace: true,
								resetScroll: false,
							});
						}}
					/>
				)
			}
		/>
	);
}

function reportPersonError(error: unknown) {
	toast.error("We could not update this person", { description: problemDetailOf(error) });
}
