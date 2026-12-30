import { use, type ComponentProps } from "react";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { ActivityDetailSource } from "./activity-grammar";

import { personLevel } from "./activity-search";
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
