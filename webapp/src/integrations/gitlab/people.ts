import { FolderIcon } from "lucide-react";
import type { PeopleAdapter, PeopleColumn, PeoplePlaceView } from "@/integrations/places/people";
import { Mark } from "./components/Mark";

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
export const people: PeopleAdapter = {
	places: new Map<string, PeoplePlaceView>([
		["GROUP", { name: "Group", teamSetup: true, icon: Mark, children: "Subgroups", columns }],
		[
			"SUBGROUP",
			{ name: "Subgroup", teamSetup: true, icon: FolderIcon, children: "Subgroups", columns },
		],
	]),
};
