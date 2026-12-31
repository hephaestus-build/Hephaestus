import type {
	InfiniteData,
	QueryKey,
	UseInfiniteQueryOptions,
	UseQueryOptions,
} from "@tanstack/react-query";
import type { Person } from "@/api/types.gen";
import type { Glyph, LibraryAdapter } from "@/integrations/define-integration";
import type { PicturedStructure } from "@/integrations/levels/StructurePicture";
import { address } from "@/lib/external-address";

export interface StructureMembership {
	person: string;
	roleName?: string;
	origin?: string;
	from?: string;
	expiresAt?: string;
}

/** A repository or project that an organization, team or group holds. It has no members here. */
export interface HeldWork {
	key: string;
	name: string;
	href?: string;
}

export interface Structure extends PicturedStructure {
	key: string;
	tool: LibraryAdapter;
	kind: string;
	/** The server of the tool, if it is not the tool's public one. */
	host?: string;
	membersVisible: boolean;
	/** Only workspace admins get it: whether the team or group is left out of workspace activity. */
	hidden?: boolean;
	children: Structure[];
	members: StructureMembership[];
	holds: HeldWork[];
	href?: string;
}

/** One membership as the tool gives it, with keys in place of names. */
export interface MembershipFact {
	person: string;
	account: string;
	/** The organization, team or group. */
	in: string;
	roleName?: string;
	origin?: string;
	/** The group that gives an inherited or invited membership. */
	from?: string;
	expiresAt?: Date | string;
}

/** The role and source that every tool's membership answer shares. Each tool adds its own pointer. */
export interface MembershipAnswer {
	role?: { name: string };
	origin?: string;
	expiresAt?: Date | string;
}

/**
 * The key of an organization, team or group in the page and its address. An id is unique only in
 * its own list, so the key names the tool and the list.
 */
export function structureKey(tool: string, noun: string, id: string) {
	return `${tool}.${noun}.${id}`;
}

/** The tool, the list and the id that a key names. An id can hold a dot. */
export function parseStructureKey(key?: string) {
	const [tool, noun, ...id] = key?.split(".") ?? [];
	return tool !== undefined && noun !== undefined && id.length > 0
		? { tool, noun, id: id.join(".") }
		: undefined;
}

export interface PeopleColumn {
	title: string;
	detail?: (value: string) => string;
	text: (member: StructureMembership, structure: Structure) => string | undefined;
}

export interface StructureView {
	name: string;
	icon: Glyph;
	children?: string;
	/** What the repositories or projects in it are called, with their icon. */
	holds?: { title: string; icon: Glyph };
	/** Whether a workspace admin can leave it out of workspace activity. */
	hides?: boolean;
	columns: readonly PeopleColumn[];
}

export interface PeopleAdapter {
	structures: ReadonlyMap<string, StructureView>;
}

export function allStructures(structures: Structure[]): Structure[] {
	return structures.flatMap((structure) => [structure, ...allStructures(structure.children)]);
}

/** Children under their parent and the rest as roots, each list by name. */
export function nest(
	nodes: ReadonlyMap<string, Structure>,
	parentOf: (key: string) => string | undefined,
) {
	const roots: Structure[] = [];
	for (const [key, node] of nodes) {
		const parentKey = parentOf(key);
		const parent = parentKey === undefined ? undefined : nodes.get(parentKey);
		(parent?.children ?? roots).push(node);
	}
	const byName = (a: Structure, b: Structure) => a.name.localeCompare(b.name);
	for (const node of nodes.values()) {
		node.children.sort(byName);
		node.holds.sort((a, b) => a.name.localeCompare(b.name));
	}
	for (const root of roots) {
		root.mark = root.tool.mark;
	}
	return roots.sort(byName);
}

/** An organization, team or group as its tool lists it. The page nests them. */
export interface ListedStructure {
	key: string;
	kind: string;
	name: string;
	/** The key of what holds it directly. */
	parent?: string;
	server?: string;
	url?: string;
	avatarUrl?: string;
	membersVisible: boolean;
	hidden?: boolean;
}

/** A repository or project, with the key of each organization, team or group that holds it. */
export interface ListedWork {
	key: string;
	name: string;
	url?: string;
	in: readonly string[];
}

/** The answer of one list of a tool, in the words of the page. */
export interface StructurePart {
	structures?: readonly ListedStructure[];
	work?: readonly ListedWork[];
}

/** The tree of one tool from the answers of its lists. */
export function structuresOf(tool: LibraryAdapter, parts: readonly StructurePart[]): Structure[] {
	const nodes = new Map<string, Structure>();
	const parents = new Map<string, string>();
	for (const listed of parts.flatMap((part) => part.structures ?? [])) {
		const { key, kind, name, parent, server, url, avatarUrl, membersVisible, hidden } = listed;
		nodes.set(key, {
			key,
			kind,
			tool,
			name,
			icon: tool.people?.structures.get(kind)?.icon ?? tool.mark,
			avatarUrl,
			// The server answers an unknown host as empty text.
			host: server === "" || server?.toLowerCase() === tool.publicHost ? undefined : server,
			href: address(url)?.href,
			membersVisible,
			hidden,
			children: [],
			members: [],
			holds: [],
		});
		if (parent !== undefined) {
			parents.set(key, parent);
		}
	}
	for (const { key, name, url, in: holders } of parts.flatMap((part) => part.work ?? [])) {
		for (const holder of holders) {
			nodes.get(holder)?.holds.push({ key, name, href: address(url)?.href });
		}
	}
	return nest(nodes, (key) => parents.get(key));
}

/** One person in the members of an organization, team or group, as every tool answers. */
export interface MemberRow {
	person: Person;
	memberships: readonly ({ accountKey: string; fromGroupId?: string } & MembershipAnswer)[];
}
export interface MembersPage {
	content: MemberRow[];
}

/**
 * The memberships in one organization, team or group, from its own list of members. `from` gives
 * the key of the group that an inherited or invited membership comes from.
 */
export function factsOf(
	key: string,
	rows: readonly { person: { key: string }; memberships: MemberRow["memberships"] }[],
	from?: (id: string) => string,
): MembershipFact[] {
	return rows.flatMap(({ person, memberships }) =>
		memberships.map(({ accountKey, role, origin, fromGroupId, expiresAt }) => ({
			person: person.key,
			account: accountKey,
			in: key,
			roleName: role?.name,
			origin,
			from: fromGroupId === undefined ? undefined : from?.(fromGroupId),
			expiresAt,
		})),
	);
}

/** A read of one tool that answers in the words of the page. */
export type PeopleRead<Out> = UseQueryOptions<unknown, unknown, Out>;
/** The members of one organization, team or group, page by page. */
export type MembersRead = UseInfiniteQueryOptions<unknown, unknown, InfiniteData<MembersPage>>;

/**
 * A tool's generated read with what turns its answer into the words of the page. The page runs
 * reads of several tools in one list, so its type cannot name the answer of each tool.
 */
export function answering<Data, Failure, Key extends QueryKey, Out>(
	options: UseQueryOptions<Data, Failure, Data, Key>,
	select: (data: Data) => Out,
): PeopleRead<Out> {
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- The key, the read and `select` come from one set of generated options and agree with each other. The page's type only leaves out which tool they are from.
	return { ...options, select } as unknown as PeopleRead<Out>;
}

/** The same for a list in pages. `page` gives each page in the shape that every tool shares. */
export function answeringPages<Page, Failure, Key extends QueryKey, Param>(
	options: UseInfiniteQueryOptions<Page, Failure, InfiniteData<Page>, Key, Param>,
	page: (page: Page) => MembersPage,
): MembersRead {
	const select = ({ pages, pageParams }: InfiniteData<Page>) => ({
		pages: pages.map(page),
		pageParams,
	});
	// oxlint-disable-next-line typescript/no-unsafe-type-assertion -- As in `answering`: the parts come from one set of generated options.
	return { ...options, select } as unknown as MembersRead;
}

export interface MembersFilter {
	q?: string;
	automated: boolean;
	size: number;
}
export interface VisibilityWrite {
	path: { workspaceSlug: string; id: string };
	body: { hidden: boolean };
}

/**
 * What People reads from one tool, at the tool's own addresses. Each tool has a `people-reads.ts`.
 * Only the People page loads them (`people-reads.ts` beside this file).
 */
export interface PeopleReads {
	provider: string;
	/** The tool's own lists: its organizations, teams or groups, and what they hold. */
	lists: (workspaceSlug: string) => readonly PeopleRead<StructurePart>[];
	/** The members of the organization, team or group with this key. */
	members: (workspaceSlug: string, key: string, filter: MembersFilter) => MembersRead;
	memberFacts: (key: string, rows: readonly MemberRow[]) => MembershipFact[];
	/** Where the tool says that these people belong. One read takes 50 people at most. */
	memberships: (workspaceSlug: string, person: string[]) => PeopleRead<MembershipFact[]>;
	/** For workspace admins: leaves a team or group out for members, or shows it again. */
	hide: (write: VisibilityWrite) => Promise<unknown>;
	/** The operations whose answers `hide` changes. */
	hides: readonly string[];
}
