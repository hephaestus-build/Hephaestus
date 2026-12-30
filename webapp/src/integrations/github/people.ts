import { UsersRoundIcon } from "lucide-react";
import type { PeopleAdapter, PeopleColumn, PeoplePlaceView } from "@/integrations/places/people";
import { Mark } from "./components/Mark";
import { RepositoryIcon } from "./scope";

const role: PeopleColumn = {
	title: "Role",
	text: (member) => member.roleName,
};
export const people: PeopleAdapter = {
	places: new Map<string, PeoplePlaceView>([
		["REPOSITORY", { name: "Repository", icon: RepositoryIcon, columns: [] }],
		[
			"ORGANIZATION",
			{
				name: "Organization",
				icon: Mark,
				children: "Teams",
				contents: (children) => {
					if (!children.some((child) => child.kind === "REPOSITORY")) {
						return "Teams";
					}
					return children.some((child) => child.kind === "TEAM")
						? "Teams and repositories"
						: "Repositories";
				},
				columns: [role],
			},
		],
		[
			"TEAM",
			{
				name: "Team",
				teamSetup: true,
				icon: UsersRoundIcon,
				children: "Child teams",
				columns: [role],
			},
		],
	]),
};
