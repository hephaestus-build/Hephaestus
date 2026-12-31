import type {
	FigJamBoard,
	FigJamConnectorNode,
	FigJamNoteNode,
	FigJamSectionNode,
	FigJamTableNode,
} from "@/api/types.gen";
import { hasText } from "@/lib/text";

/** One section with what lies directly in it, or what lies in no section. */
export interface BoardGroup {
	section?: FigJamSectionNode;
	/** Notes, shapes and texts with words. */
	notes: FigJamNoteNode[];
	tables: { table: FigJamTableNode; notes: FigJamNoteNode[] }[];
	connectors: { connector: FigJamConnectorNode; from: string; to: string }[];
	sections: BoardGroup[];
}

const LONGEST_NAME = 60;

function empty(section?: FigJamSectionNode): BoardGroup {
	return { section, notes: [], tables: [], connectors: [], sections: [] };
}

/** The board as its sections, in the order of the board. What lies in no section comes last. */
export function boardGroups({ nodes }: Pick<FigJamBoard, "nodes">): BoardGroup[] {
	const groups = new Map<string, BoardGroup>();
	const onTable = new Map<string, FigJamNoteNode[]>();
	const names = new Map<string, string>();
	for (const node of nodes) {
		if (node.kind === "SECTION") {
			groups.set(node.id, empty(node));
			names.set(node.id, node.name);
		} else if (node.kind === "NOTE") {
			names.set(node.id, node.text);
		} else if (node.kind === "TABLE") {
			names.set(node.id, "a table");
			for (const cell of node.cells) {
				names.set(cell.id, cell.text);
				onTable.set(cell.id, []);
			}
		}
	}
	const loose = empty();
	const outer: BoardGroup[] = [];
	const parentOf = (id: string | undefined) => (id === undefined ? undefined : groups.get(id));
	const end = ({ kind, elementId }: FigJamConnectorNode["from"]) => {
		const name = elementId === undefined ? undefined : names.get(elementId)?.trim();
		if (hasText(name)) {
			return name.length > LONGEST_NAME ? `${name.slice(0, LONGEST_NAME).trimEnd()}…` : name;
		}
		if (kind === "ELEMENT") {
			return "an item without words";
		}
		return kind === "FREE" ? "no item" : "an item that was not sent";
	};
	for (const node of nodes) {
		const group = parentOf(node.parentId) ?? loose;
		switch (node.kind) {
			case "SECTION": {
				const own = groups.get(node.id);
				if (own) {
					(parentOf(node.parentId)?.sections ?? outer).push(own);
				}
				break;
			}
			case "NOTE": {
				if (hasText(node.text.trim())) {
					const cell = node.cellId === undefined ? undefined : onTable.get(node.cellId);
					(cell ?? group.notes).push(node);
				}
				break;
			}
			case "TABLE": {
				// The notes on the cells come later in the board, so the table reads them at the end.
				group.tables.push({ table: node, notes: [] });
				break;
			}
			case "CONNECTOR": {
				group.connectors.push({ connector: node, from: end(node.from), to: end(node.to) });
				break;
			}
		}
	}
	const withTableNotes = (group: BoardGroup): BoardGroup => ({
		...group,
		tables: group.tables.map(({ table }) => ({
			table,
			notes: table.cells.flatMap(({ id }) => onTable.get(id) ?? []),
		})),
		sections: group.sections.map(withTableNotes),
	});
	return [...outer, loose].map(withTableNotes).filter(hasContent);
}

function isFilled({ notes, tables, connectors, sections }: BoardGroup): boolean {
	return notes.length + tables.length + connectors.length > 0 || sections.some(isFilled);
}

function hasContent(group: BoardGroup) {
	return hasText(group.section?.name.trim()) || isFilled(group);
}

/** Each section with the ones inside it, one after the other. */
export function everyGroup(groups: readonly BoardGroup[]): BoardGroup[] {
	return groups.flatMap((group) => [group, ...everyGroup(group.sections)]);
}

/** Every note of a section, also those that lie on its tables. */
export function notesOf({ notes, tables }: BoardGroup) {
	return [...notes, ...tables.flatMap((entry) => entry.notes)];
}

/** `section:<id>` is one section. `sticky:<id>` is one sticky note in its section. */
export function boardPart(
	anchor: string,
	board: Pick<FigJamBoard, "nodes">,
): { group: BoardGroup; sticky?: FigJamNoteNode } | null {
	const separator = anchor.indexOf(":");
	const kind = anchor.slice(0, separator);
	const id = anchor.slice(separator + 1);
	const groups = everyGroup(boardGroups(board));
	if (kind === "section") {
		const group = groups.find(({ section }) => section?.id === id);
		return group && isFilled(group) ? { group } : null;
	}
	if (kind === "sticky") {
		for (const group of groups) {
			const sticky = notesOf(group).find((note) => note.id === id && note.form === "sticky");
			if (sticky) {
				return { group, sticky };
			}
		}
	}
	return null;
}
