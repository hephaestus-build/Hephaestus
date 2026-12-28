import { useQueries } from "@tanstack/react-query";
import { Link } from "@tanstack/react-router";
import { listMembershipsOptions } from "@/api/@tanstack/react-query.gen";
import { memberFilterLabel } from "@/areas/workspaces/admin/members/workspace-members";
import { ExceptionStrip } from "@/components/patterns/page/ExceptionStrip";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { accountName } from "@/lib/account-name";
import { andList } from "@/lib/text";

const filters = ["NOT_SIGNED_IN", "NO_AI", "OUTSIDE_REVIEW_SCOPE", "NO_TEAM"] as const;

export function PeopleExceptions({
	workspaceSlug,
	hasTeams,
}: {
	workspaceSlug: string;
	hasTeams: boolean;
}) {
	const params = { workspaceSlug };
	const shown = filters.filter((filter) => hasTeams || filter !== "NO_TEAM");
	const queries = useQueries({
		queries: shown.map((filter) =>
			listMembershipsOptions({
				path: params,
				query: {
					size: 2,
					sort: ["name,asc"],
					...(filter === "NO_TEAM" ? { withoutTeam: true, active: true } : { filter }),
				},
			}),
		),
	});
	const failed = queries.find((query) => query.isError);
	return (
		<>
			<ExceptionStrip
				groups={shown.flatMap((filter, index) => {
					const query = queries[index];
					if (query === undefined) {
						return [];
					}
					const { data, isError } = query;
					if (!data || isError) {
						return [];
					}
					return [
						{
							label: filter === "NO_TEAM" ? "No team" : memberFilterLabel(filter),
							count: data.totalElements,
							names: andList.format(data.content.map(({ account }) => accountName(account))),
							render: (
								<Link
									data-agent-hidden={filter === "NO_AI" || undefined}
									to="/w/$workspaceSlug/people/manage"
									params={params}
									search={filter === "NO_TEAM" ? { team: "none" } : { choice: filter }}
								/>
							),
						},
					];
				})}
			/>
			{failed && (
				<QueryErrorAlert
					title="Couldn’t load some member lists"
					error={failed.error}
					pending={queries.some((query) => query.isFetching)}
					onRetry={() => {
						for (const query of queries) {
							if (query.isError) {
								void query.refetch();
							}
						}
					}}
				/>
			)}
		</>
	);
}
