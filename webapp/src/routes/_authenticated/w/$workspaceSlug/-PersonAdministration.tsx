import { useMutation, useQueryClient } from "@tanstack/react-query";
import { updatePersonAccountMutation, updatePersonMutation } from "@/api/@tanstack/react-query.gen";
import { ActivityVisibility } from "@/areas/organizations/membership/people/ActivityVisibility";
import type { DirectoryEntry } from "@/areas/organizations/membership/people/PeopleDirectory";
import { PersonAccounts } from "@/areas/organizations/membership/people/PersonAccounts";
import { problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { invalidateWorkspaceReads } from "@/runtime/tanstack-query/invalidate-workspace-reads";
import { MEMBER_VISIBILITY_READS } from "@/runtime/tanstack-query/member-visibility-reads";

/**
 * What a workspace admin can set on the page of a person: how each account counts, and for somebody
 * without a membership, whether they show in workspace activity. A member is hidden under Members, so
 * their page only says it.
 */
export default function PersonAdministration({
	workspaceSlug,
	person,
}: {
	workspaceSlug: string;
	person: DirectoryEntry;
}) {
	const queryClient = useQueryClient();
	const refresh = async (workspace: string) =>
		invalidateWorkspaceReads(queryClient, workspace, MEMBER_VISIBILITY_READS);
	const refuse = (error: unknown, title: string, workspace: string) => {
		// Nothing was saved. A person whom this admin cannot see leaves the page with the next read.
		if (problemStatusOf(error) === 404) {
			toast.error(`You can no longer see ${person.name}`, {
				description: `Nothing changed in workspace ${workspace}.`,
			});
		} else {
			toast.error(title, {
				description: `${problemDetailOf(error)} In workspace ${workspace}.`,
			});
		}
		void refresh(workspace);
	};
	const loginOf = (accountKey: string) =>
		person.accounts.find((account) => account.key === accountKey)?.login ?? person.name;
	const automation = useMutation({
		...updatePersonAccountMutation(),
		onSuccess: async (_data, { path, body }) => {
			const login = loginOf(path.accountKey);
			toast.success(
				body.automated ? `${login} is treated as automation` : `${login} counts as a person`,
				{ description: `In workspace ${path.workspaceSlug}.` },
			);
			await refresh(path.workspaceSlug);
		},
		onError: (error, { path }) =>
			refuse(
				error,
				`We could not change how ${loginOf(path.accountKey)} counts`,
				path.workspaceSlug,
			),
	});
	const visibility = useMutation({
		...updatePersonMutation(),
		onSuccess: async (_data, { path, body }) => {
			toast.success(
				body.hidden
					? `${person.name} is hidden from activity`
					: `${person.name} is shown in activity again`,
				{ description: `In workspace ${path.workspaceSlug}.` },
			);
			await refresh(path.workspaceSlug);
		},
		onError: (error, { path, body }) =>
			refuse(
				error,
				body.hidden
					? `We could not hide ${person.name} from activity`
					: `We could not show ${person.name} in activity again`,
				path.workspaceSlug,
			),
	});
	const path = { workspaceSlug, personKey: person.id };
	return (
		<section aria-label="Activity" className="space-y-2" data-agent-hidden>
			<h2 className="font-semibold">Activity</h2>
			<PersonAccounts
				accounts={person.accounts}
				pending={automation.isPending ? automation.variables.path.accountKey : undefined}
				onChange={(accountKey, automated) =>
					automation.mutate({ path: { ...path, accountKey }, body: { automated } })
				}
			/>
			{person.accountId !== undefined && person.hidden === true && (
				<ActivityVisibility name={person.name} hidden />
			)}
			{person.accountId === undefined && (
				<ActivityVisibility
					name={person.name}
					hidden={person.hidden === true}
					pending={visibility.isPending}
					onChange={(hidden) => visibility.mutate({ path, body: { hidden } })}
				/>
			)}
		</section>
	);
}
