import { UsersRoundIcon } from "lucide-react";
import type { PeopleAdapter, PeopleColumn, StructureView } from "@/domain/people/structure";
import { Mark } from "./components/Mark";
import { RepositoryIcon } from "./scope";
import { tool } from "./tool";

const role: PeopleColumn = {
	title: "Role",
	text: (member) => member.roleName,
};
const holds = { title: "Repositories", icon: RepositoryIcon };

export const people: PeopleAdapter = {
	provider: tool.provider,
	structures: new Map<string, StructureView>([
		[
			"ORGANIZATION",
			{ name: "Organization", icon: Mark, children: "Teams", holds, columns: [role] },
		],
		[
			"TEAM",
			{
				name: "Team",
				hides: true,
				icon: UsersRoundIcon,
				children: "Child teams",
				holds,
				columns: [role],
			},
		],
	]),
};
