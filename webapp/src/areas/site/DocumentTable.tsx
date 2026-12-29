import { isValidElement, type ReactNode } from "react";

import { Table } from "@/components/ui/table";

/** A cell with more than a short phrase makes a column too narrow to read. */
const LONG_CELL = 60;

/**
 * A table of a document. With long cells, each row becomes a block: its first cell is the title, and
 * the others stand below their column's name.
 */
export function DocumentTable({ children }: { children?: ReactNode }) {
	const [head, ...rows] = rowsOf(children);
	if (!rows.some((cells) => cells.some((cell) => textOf(cell).length > LONG_CELL))) {
		return <Table>{children}</Table>;
	}
	return (
		// oxlint-disable-next-line shadcn/no-unknown-classes -- The typography plugin reads it as a selector.
		<ul className="not-prose my-6 divide-y border-y text-sm">
			{rows.map(([title, ...cells], row) => (
				<li key={row} className="space-y-4 py-5">
					<p className="text-pretty">{title}</p>
					<dl className="space-y-3">
						{cells.map((cell, index) => (
							<div key={index} className="grid gap-x-4 gap-y-0.5 sm:grid-cols-[8rem_minmax(0,1fr)]">
								<dt className="text-muted-foreground">{head?.[index + 1]}</dt>
								<dd className="min-w-0 text-pretty">{cell}</dd>
							</div>
						))}
					</dl>
				</li>
			))}
		</ul>
	);
}

/** The rows of a table, each as the contents of its cells. */
function rowsOf(table: ReactNode): ReactNode[][] {
	return childrenOf(table)
		.flatMap((part) => childrenOf(part))
		.map((row) => childrenOf(row).map(contentOf));
}

function childrenOf(node: ReactNode): ReactNode[] {
	return listOf(isValidElement(node) ? contentOf(node) : node).filter((child) =>
		isValidElement(child),
	);
}

function contentOf(node: ReactNode): ReactNode {
	return isValidElement<{ children?: ReactNode }>(node) ? node.props.children : undefined;
}

function listOf(node: ReactNode): ReactNode[] {
	return typeof node === "object" && node !== null && Symbol.iterator in node
		? [...node].flatMap(listOf)
		: [node];
}

function textOf(node: ReactNode): string {
	return listOf(node)
		.map((child) => {
			if (isValidElement(child)) {
				return textOf(contentOf(child));
			}
			return typeof child === "string" || typeof child === "number" ? String(child) : "";
		})
		.join("");
}
