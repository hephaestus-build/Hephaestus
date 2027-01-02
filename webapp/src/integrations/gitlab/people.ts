import { FolderIcon } from "lucide-react";
import type { PeopleAdapter, PeopleColumn, StructureView } from "@/domain/people/structure";
import { Mark } from "./components/Mark";
import { ProjectIcon } from "./declaration/scope";
import { tool } from "./tool";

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
const group = {
	hides: true,
	children: "Subgroups",
	holds: { title: "Projects", icon: ProjectIcon },
	columns,
};

export const people: PeopleAdapter = {
	provider: tool.provider,
	structures: new Map<string, StructureView>([
		["GROUP", { name: "Group", icon: Mark, ...group }],
		["SUBGROUP", { name: "Subgroup", icon: FolderIcon, ...group }],
	]),
};
