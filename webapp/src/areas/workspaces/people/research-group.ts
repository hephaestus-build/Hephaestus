import { FeatherIcon, LibraryIcon } from "lucide-react";
import type { LibraryAdapter } from "@/integrations/define-integration";
import type {
	PeoplePlace,
	PlaceMembership,
	PeopleColumn,
	PeoplePlaceView,
} from "@/integrations/places/people";
import { byProvider } from "@/integrations/registry";
import { storyAvatar } from "@/stories/people-story-data";
import type { DirectoryData, DirectoryEntry } from "./PeopleDirectory";

const names = [
	"Ada Lindqvist",
	"Amara Okafor",
	"An Tran",
	"Ari Flores",
	"Asha Raman",
	"Ben Liu",
	"Bo Andersen",
	"Camille Blanc",
	"Chen Wei",
	"Cleo Santos",
	"Daniel Kwon",
	"Dara Kim",
	"David Rossi",
	"Edda Berg",
	"Elena García",
	"Emeka Nwosu",
	"Evan Smith",
	"Farah Haddad",
	"Fatima Ali",
	"Felipe Costa",
	"Gus Moreau",
	"Hana Sato",
	"Ida Larsen",
	"Imani Cole",
	"Ivan Novak",
	"Jo Martin",
	"Jules Bernard",
	"Kofi Mensah",
	"Lea König",
	"Lin Park",
	"Luis Costa",
	"Mara Klein",
	"Mira Singh",
	"Nora Ibrahim",
	"Omar Musa",
	"Paulo Silva",
	"Priya Das",
	"Rosa Moretti",
	"Sam Park",
	"Yara Salem",
];
const pressColumns: PeopleColumn[] = [
	{ title: "Editorial role", text: (member) => member.roleName },
	{ title: "Edition", text: (member) => member.from },
];
const quillroom: LibraryAdapter = {
	name: "Quillroom",
	provider: "QUILLROOM",
	mark: FeatherIcon,
	people: {
		places: new Map<string, PeoplePlaceView>([
			["PRESS", { name: "Press", icon: LibraryIcon, children: "Desks", columns: pressColumns }],
			["DESK", { name: "Desk", icon: FeatherIcon, columns: pressColumns }],
		]),
	},
};
function tool(provider: string) {
	const value = byProvider.get(provider);
	if (!value) {
		throw new Error(provider);
	}
	return value;
}
const github = tool("GITHUB");
const gitlab = tool("GITLAB");
const slack = tool("SLACK");
const outline = tool("OUTLINE");

function place(
	adapter: LibraryAdapter,
	key: string,
	name: string,
	kind: string,
	children: PeoplePlace[] = [],
): PeoplePlace {
	const info = adapter.people?.places.get(kind);
	return {
		key,
		name,
		kind,
		tool: adapter,
		icon: info?.icon ?? adapter.mark,
		children,
		members: [],
		href: `https://${adapter.provider.toLowerCase()}.example.org/${key}`,
	};
}
const pictures: [string, string][] = [
	["#3c5a94", "M6 26 16 5l10 21h-6l-4-10-4 10z"],
	["#086b68", "M6 8h20v16H6zM10 12v8h12v-8z"],
	["#95612c", "M16 28C-3 15 13 5 26 5 26 18 24 24 16 28Z"],
	["#694bb0", "M9 24a6 6 0 0 1-1-12 8 8 0 0 1 16 2 5 5 0 0 1 0 10Z"],
	["#146299", "M6 26V16h4v10zm8 0V6h4v20zm8 0V11h4v15z"],
	["#a13d67", "M5 6h22v15H16l-7 6v-6H5z"],
	["#447339", "M6 5h20v22H6zM11 9v14h2V9z"],
	["#55413a", "M6 26 16 6h10L16 26z"],
];
function picture(index: number) {
	const logo = pictures[index];
	if (!logo) {
		throw new Error("Missing story logo");
	}
	const [color, path] = logo;
	const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 32 32"><rect width="32" height="32" fill="${color}"/><path fill-rule="evenodd" d="${path}" fill="white"/></svg>`;
	return `data:image/svg+xml,${encodeURIComponent(svg)}`;
}

function membership(root: PeoplePlace, index: number, person: string): PlaceMembership {
	const member: PlaceMembership = { person, roleName: index % 13 === 0 ? "Owner" : "Member" };
	if (root.tool === gitlab) {
		member.roleName = ["Maintainer", "Developer", "Reporter", "Guest", "Planner", "Owner"][
			index % 6
		];
		member.origin = ["DIRECT", "INHERITED", "INVITED"][index % 3];
		member.from = [undefined, "University", "Visiting scholars"][index % 3];
		if (root.key === "21/1" && index % 5 === 1) {
			member.expiresAt = "30 June 2027";
		}
	}
	if (root.tool === slack || root.tool === outline) {
		return { person };
	}
	if (root.tool === quillroom) {
		member.roleName = index % 4 === 0 ? "Editor" : "Correspondent";
		member.from = "Winter 2027";
	}
	return member;
}

function join(root: PeoplePlace, index: number, person: DirectoryEntry) {
	const adapter = root.tool;
	const key = `${adapter.provider}-${index}`;
	let account = person.accounts.find((item) => item.key === key);
	if (!account) {
		let login = person.name.split(" ")[0]?.toLowerCase() ?? "";
		if (adapter === gitlab) {
			login += "-lab";
		}
		if (adapter === slack || adapter === outline) {
			login = person.name;
		}
		account = {
			key,
			tool: adapter,
			login,
			places: [],
			href: `https://${adapter.provider.toLowerCase()}.example.org/u/${index}`,
		};
		person.accounts.push(account);
	}
	const member = membership(root, index, person.id);
	root.members.push(member);
	account.places.push(root.key);
	for (const [j, child] of root.children.entries()) {
		if (j !== index % root.children.length && !(index % 7 === 0 && j === 1)) {
			continue;
		}
		const sub = { ...member };
		if (adapter === github) {
			sub.roleName = index % 5 === 0 ? "Maintainer" : "Member";
		}
		if (adapter === gitlab && index % 2 === 0) {
			sub.origin = "INHERITED";
			sub.from = root.name;
		}
		child.members.push(sub);
		account.places.push(child.key);
		if (index % 2 === 0) {
			for (const leaf of child.children) {
				leaf.members.push(sub);
				account.places.push(leaf.key);
			}
		}
	}
}

function included(i: number, index: number) {
	return (
		[
			true,
			index % 5 !== 4,
			index % 5 !== 3,
			index % 4 !== 3,
			index % 3 === 0,
			index % 5 !== 2,
			index % 4 === 0,
			true,
		][i] === true
	);
}

export function researchGroup({ withPress = false } = {}): DirectoryData {
	const places = [
		place(github, "11/org-1", "Atlas Lab", "ORGANIZATION", [
			place(github, "11/2", "Platform", "TEAM", [place(github, "11/3", "API", "TEAM")]),
			place(github, "11/4", "Research software", "TEAM"),
			place(github, "11/5", "Lab operations", "TEAM"),
		]),
		place(github, "12/org-1", "Open Robotics", "ORGANIZATION", [
			place(github, "12/2", "Navigation", "TEAM"),
			place(github, "12/3", "Simulation", "TEAM"),
		]),
		place(github, "13/org-1", "Field Studies", "ORGANIZATION", [
			place(github, "13/2", "Sensors", "TEAM"),
			place(github, "13/3", "Data collection", "TEAM"),
		]),
		place(gitlab, "21/1", "Research Cloud", "GROUP", [
			place(gitlab, "21/2", "Experiments", "SUBGROUP"),
			place(gitlab, "21/3", "Compute", "SUBGROUP"),
		]),
		place(gitlab, "22/1", "Data Commons", "GROUP", [
			place(gitlab, "22/2", "Archives", "SUBGROUP"),
			place(gitlab, "22/3", "Publication", "SUBGROUP"),
		]),
		place(slack, "31/1", "Atlas Research", "WORKSPACE", [
			place(slack, "31/2", "#research", "CHANNEL"),
			place(slack, "31/3", "#field-notes", "CHANNEL"),
		]),
		place(outline, "41/1", "Lab handbook", "WORKSPACE", [
			place(outline, "41/2", "Getting started", "COLLECTION"),
			place(outline, "41/3", "Experiment guides", "COLLECTION"),
		]),
		...(withPress
			? [
					place(quillroom, "51/1", "Field Notes", "PRESS", [
						place(quillroom, "51/2", "Science desk", "DESK"),
					]),
				]
			: []),
	];
	for (const [index, root] of places.entries()) {
		root.mark = root.tool.mark;
		root.avatarUrl = picture(index);
	}
	const people: DirectoryEntry[] = [];
	for (const [index, name] of names.entries()) {
		const entry: DirectoryEntry = {
			id: `member-${index + 1}`,
			accountId: String(index + 1),
			name,
			avatarUrl: storyAvatar(index),
			accounts: [],
		};
		people.push(entry);
		const separate: DirectoryEntry = {
			id: `member-${index + 101}`,
			name,
			avatarUrl: entry.avatarUrl,
			accounts: [],
		};
		for (const [i, root] of places.entries()) {
			if (index === 5 ? i === 0 : included(i, index)) {
				join(root, index, root.tool === gitlab && index % 9 === 1 ? separate : entry);
			}
		}
		if (separate.accounts.length > 0) {
			people.push(separate);
		}
	}
	return { people, places, linkAccount: gitlab };
}
