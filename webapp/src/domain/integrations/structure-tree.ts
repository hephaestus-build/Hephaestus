import type { LibraryAdapter } from "@/domain/integrations/contract/define-integration";
import type { PeopleAdapter, Structure, StructurePart } from "@/domain/people/structure";
import { address } from "@/lib/external-address";

const adapters = new Map(
	Object.values(
		import.meta.glob<PeopleAdapter>("../../integrations/*/people.ts", {
			eager: true,
			import: "people",
		}),
	).map((adapter) => [adapter.provider, adapter]),
);

/**
 * How a tool shows an organization, team or group. As the reads of People, it is not on the tool's
 * adapter: only People draws it, and each page that names work loads the adapters.
 */
export function structureView({ tool, kind }: Pick<Structure, "tool" | "kind">) {
	return adapters.get(tool.provider)?.structures.get(kind);
}

function byName(a: { name: string }, b: { name: string }) {
	return a.name.localeCompare(b.name);
}

/** Children under their parent and the rest as roots, each list by name. */
function nest(
	nodes: ReadonlyMap<string, Structure>,
	parentOf: (key: string) => string | undefined,
) {
	const roots: Structure[] = [];
	for (const [key, node] of nodes) {
		const parentKey = parentOf(key);
		const parent = parentKey === undefined ? undefined : nodes.get(parentKey);
		(parent?.children ?? roots).push(node);
	}
	for (const node of nodes.values()) {
		node.children.sort(byName);
		node.holds.sort(byName);
	}
	for (const root of roots) {
		root.mark = root.tool.mark;
	}
	return roots.sort(byName);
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
			icon: structureView({ tool, kind })?.icon ?? tool.mark,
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
