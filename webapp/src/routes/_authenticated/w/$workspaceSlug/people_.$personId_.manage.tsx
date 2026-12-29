import { useQuery, useMutation, useQueryClient } from "@tanstack/react-query";
import { Link, createFileRoute } from "@tanstack/react-router";
import { EllipsisIcon } from "lucide-react";
import {
	getWorkspacePersonOptions,
	updateActivityAutomationMutation,
	updatePublicActivityObjectionMutation,
} from "@/api/@tanstack/react-query.gen";
import type { WorkspacePerson } from "@/api/types.gen";
import { HidePersonAction } from "@/areas/work/activity/HidePersonAction";
import { ManagePage } from "@/components/patterns/page/ManagePage";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Skeleton } from "@/components/ui/skeleton";
import { pageHead } from "@/lib/page-title";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";
import { useQueryReadRefusal } from "@/runtime/tanstack-query/use-query-read-refusal";
import { personSearch } from "./-people-search";
import { PeopleAdminView } from "./-PeopleAdmin";

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/people_/$personId_/manage")({
	validateSearch: personSearch,
	head: pageHead("Manage person"),
	staticData: { workspaceAccess: { role: "ADMIN", instanceAdmin: true } },
	component: ManagePerson,
});
function ManagePerson() {
	const params = Route.useParams();
	const options = getWorkspacePersonOptions({ path: params });
	const profile = useQuery(options);
	useQueryReadRefusal(options.queryKey, profile.isError, profile.error);
	const person = profile.isError ? undefined : profile.data;
	const actions = usePersonActivityActions({
		workspaceSlug: params.workspaceSlug,
		person,
		userId: person?.workAuthorId ?? undefined,
	});
	const render = <Link to="/w/$workspaceSlug/people/$personId" params={params} search />;
	if (person && !person.id.startsWith("scm-")) {
		return (
			<PeopleAdminView
				params={params}
				search={{}}
				subject={{ accountId: person.id, name: person.name, back: render, actions }}
			/>
		);
	}
	return (
		<ManagePage
			title={person ? `Manage ${person.name}` : "Manage person"}
			width="focused"
			backTo={{ name: person?.name ?? "Person", render }}
		>
			{profile.isError && (
				<QueryErrorAlert
					error={profile.error}
					title="Couldn’t load this person"
					pending={profile.isFetching}
					onRetry={() => {
						void profile.refetch();
					}}
				/>
			)}
			{profile.isPending ? <Skeleton className="h-16" /> : actions}
		</ManagePage>
	);
}

function usePersonActivityActions({
	workspaceSlug,
	person,
	userId,
}: {
	workspaceSlug: string;
	person: WorkspacePerson | undefined;
	userId: number | undefined;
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
	return userId !== undefined && person !== undefined && person.workKind !== "BOT" ? (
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
					<Button variant="outline" size="sm" pending={pending} aria-label="Person actions" />
				}
			>
				<EllipsisIcon /> Activity settings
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
