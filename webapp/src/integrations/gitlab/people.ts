import { FolderIcon } from "lucide-react";
import type {
	PeopleAdapter,
	PeopleColumn,
	PeoplePlace,
	PeoplePlaceView,
} from "@/integrations/places/people";
import { Mark } from "./components/Mark";
import { ProjectIcon } from "./scope";

const sources = new Map([
	["DIRECT", "Direct"],
	["INHERITED", "Inherited"],
	["INVITED", "Invited"],
]);
const columns: PeopleColumn[] = [
	{ title: "Role", text: (member) => member.roleName },
	{
		title: "Source",
		text: ({ origin, from }) => {
			if (from !== undefined && origin === "INHERITED") {
				return `Inherited from ${from}`;
			}
			if (from !== undefined && origin === "INVITED") {
				return `Invited from ${from}`;
			}
			return sources.get(origin ?? "");
		},
	},
	{ title: "Expires", text: (member) => member.expiresAt, detail: (value) => `Expires ${value}` },
];
function contents(children: PeoplePlace[]) {
	if (!children.some((child) => child.kind === "PROJECT")) {
		return "Subgroups";
	}
	return children.some((child) => child.kind === "SUBGROUP")
		? "Subgroups and projects"
		: "Projects";
}

export const people: PeopleAdapter = {
	places: new Map<string, PeoplePlaceView>([
		["PROJECT", { name: "Project", icon: ProjectIcon, columns }],
		[
			"GROUP",
			{ name: "Group", teamSetup: true, icon: Mark, children: "Subgroups", contents, columns },
		],
		[
			"SUBGROUP",
			{
				name: "Subgroup",
				teamSetup: true,
				icon: FolderIcon,
				children: "Subgroups",
				contents,
				columns,
			},
		],
	]),
};
