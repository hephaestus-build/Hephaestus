import { Link, linkOptions, useSearch } from "@tanstack/react-router";
import { use, type ComponentProps } from "react";
import { useDetailLink } from "@/components/patterns/details/DetailBoundary";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { ActivityDetailSource } from "./activity-grammar";

import { personLevel, workSearchSchema } from "./activity-search";
import type { ActivityPeopleTableProps } from "./ActivityPeopleTable";

type PersonLink = ActivityPeopleTableProps["personLink"];

/** On workspace activity a name opens the person's level over the page. */
export const personLevelLink: PersonLink = ({ login }) => <PersonLinkWithSource login={login} />;
function PersonLinkWithSource({
	login,
	...props
}: { login: string } & Omit<ComponentProps<typeof DetailStackLink>, "entry">) {
	const source = use(ActivityDetailSource);
	return (
		<DetailStackLink
			{...props}
			entry={personLevel(login)}
			levelSearch={source === undefined ? undefined : { source }}
		/>
	);
}

export function ActivityPersonLink({
	workspaceSlug,
	personId,
	source,
	...props
}: Omit<ComponentProps<"a">, "href"> & {
	workspaceSlug: string;
	personId: number;
	source: string;
}) {
	const detailLink = useDetailLink();
	const { range, from, to, team, repo } = workSearchSchema.parse(useSearch({ strict: false }));
	return (
		<Link
			{...props}
			{...detailLink(
				linkOptions({
					to: "/w/$workspaceSlug/people/$personId",
					params: { workspaceSlug, personId: String(personId) },
					search: { source, range, from, to, team, repo },
				}),
			)}
		/>
	);
}
