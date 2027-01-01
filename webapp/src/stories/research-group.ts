import type {
	DirectoryData,
	DirectoryEntry,
} from "@/areas/organizations/membership/people/PeopleDirectory";
import type { LibraryAdapter } from "@/domain/integrations/contract/define-integration";
import { byProvider } from "@/domain/integrations/registry";
import { structureView } from "@/domain/integrations/structure-tree";
import type { Structure, StructureMembership } from "@/domain/people/structure";
import { storyAvatar } from "@/stories/people-story-data";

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

function structure(
	adapter: LibraryAdapter,
	key: string,
	name: string,
	kind: string,
	children: Structure[] = [],
): Structure {
	const info = structureView({ tool: adapter, kind });
	return {
		key,
		name,
		kind,
		membersVisible: true,
		tool: adapter,
		icon: info?.icon ?? adapter.mark,
		children,
		members: [],
		holds: [],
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

function membership(root: Structure, index: number, person: string): StructureMembership {
	const member: StructureMembership = { person, roleName: index % 13 === 0 ? "Owner" : "Member" };
	if (root.tool === gitlab) {
		member.roleName = ["Maintainer", "Developer", "Reporter", "Guest", "Planner", "Owner"][
			index % 6
		];
		member.origin = ["DIRECT", "INHERITED", "INVITED"][index % 3];
		member.from = [undefined, "University", "Visiting scholars"][index % 3];
		if (root.key === "gitlab.group.21-1" && index % 5 === 1) {
			member.expiresAt = "30 June 2027";
		}
	}
	return member;
}

function accountOf(adapter: LibraryAdapter, index: number, person: DirectoryEntry) {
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
			automated: false,
			structures: [],
			href: `https://${adapter.provider.toLowerCase()}.example.org/u/${index}`,
		};
		person.accounts.push(account);
	}
	return account;
}

function join(root: Structure, index: number, person: DirectoryEntry) {
	const adapter = root.tool;
	const account = accountOf(adapter, index, person);
	const member = membership(root, index, person.id);
	root.members.push(member);
	account.structures.push(root.key);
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
		account.structures.push(child.key);
		if (index % 2 === 0) {
			for (const leaf of child.children) {
				leaf.members.push(sub);
				account.structures.push(leaf.key);
			}
		}
	}
}

function included(i: number, index: number) {
	return [true, index % 5 !== 4, index % 5 !== 3, index % 4 !== 3, index % 3 === 0][i] === true;
}

function held(adapter: LibraryAdapter, noun: string, ...titles: string[]) {
	return titles.map((name) => ({
		key: `${noun}/${name}`,
		name,
		href: `https://${adapter.provider.toLowerCase()}.example.org/${name}`,
	}));
}

export function researchGroup(): DirectoryData {
	const structures = [
		structure(github, "github.organization.11", "Atlas Lab", "ORGANIZATION", [
			structure(github, "github.team.11-2", "Platform", "TEAM", [
				structure(github, "github.team.11-3", "API", "TEAM"),
			]),
			structure(github, "github.team.11-4", "Research software", "TEAM"),
			structure(github, "github.team.11-5", "Lab operations", "TEAM"),
		]),
		structure(github, "github.organization.12", "Open Robotics", "ORGANIZATION", [
			structure(github, "github.team.12-2", "Navigation", "TEAM"),
			structure(github, "github.team.12-3", "Simulation", "TEAM"),
		]),
		structure(github, "github.organization.13", "Field Studies", "ORGANIZATION", [
			structure(github, "github.team.13-2", "Sensors", "TEAM"),
			structure(github, "github.team.13-3", "Data collection", "TEAM"),
		]),
		structure(gitlab, "gitlab.group.21-1", "Research Cloud", "GROUP", [
			structure(gitlab, "gitlab.group.21-2", "Experiments", "SUBGROUP"),
			structure(gitlab, "gitlab.group.21-3", "Compute", "SUBGROUP"),
		]),
		structure(gitlab, "gitlab.group.22-1", "Data Commons", "GROUP", [
			structure(gitlab, "gitlab.group.22-2", "Archives", "SUBGROUP"),
			structure(gitlab, "gitlab.group.22-3", "Publication", "SUBGROUP"),
		]),
	];
	for (const [index, root] of structures.entries()) {
		root.mark = root.tool.mark;
		root.avatarUrl = picture(index);
	}
	structures[0]?.holds.push(...held(github, "repository", "atlas", "atlas-docs", "field-kit"));
	structures[0]?.children[0]?.holds.push(...held(github, "repository", "atlas", "atlas-docs"));
	structures[3]?.holds.push(...held(gitlab, "project", "cluster", "notebooks"));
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
		for (const [i, root] of structures.entries()) {
			if (index === 5 ? i === 0 : included(i, index)) {
				join(root, index, root.tool === gitlab && index % 9 === 1 ? separate : entry);
			}
		}
		// Slack and Outline give accounts and no structure of their own here.
		if (index % 5 !== 2) {
			accountOf(slack, index, entry);
		}
		if (index % 4 === 0) {
			accountOf(outline, index, entry);
		}
		if (separate.accounts.length > 0) {
			people.push(separate);
		}
	}
	return { people, structures };
}
