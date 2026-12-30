import { type DocumentHeading, plainText } from "./document-outline";

interface MarkdownNode {
	type: string;
	value?: string;
	children?: MarkdownNode[];
	data?: { hProperties?: Record<string, unknown> };
}

/** Gives each heading of a part of the document its fragment, so a link to `#fragment` finds it. */
export function remarkHeadingIds({ headings }: { headings: readonly DocumentHeading[] }) {
	return (tree: MarkdownNode) => {
		const left = [...headings];
		for (const node of tree.children ?? []) {
			const at =
				node.type === "heading"
					? left.findIndex(({ label }) => label === plainText(textOf(node)))
					: -1;
			const [heading] = at === -1 ? [] : left.splice(at, 1);
			if (heading !== undefined) {
				node.data = { ...node.data, hProperties: { id: heading.id } };
			}
		}
	};
}

function textOf({ value, children = [] }: MarkdownNode): string {
	return value ?? children.map(textOf).join("");
}
