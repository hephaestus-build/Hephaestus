import { UsersRoundIcon } from "lucide-react";
import type { PeopleAdapter, PeopleColumn, PeoplePlaceView } from "@/integrations/places/people";
import { Mark } from "./components/Mark";

const role: PeopleColumn = {
	title: "Role",
	text: (member) => member.roleName,
};
export const people: PeopleAdapter = {
	places: new Map<string, PeoplePlaceView>([
		[
			"ORGANIZATION",
			{
				name: "Organization",
				icon: Mark,
				children: "Teams",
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
