/**
 * Test fakes of FigJam nodes that keep the semantics of Figma's plugin API, so that a test fails where Figma fails.
 * A plain object literal does not: its methods run with any `this`, and it can hold members that Figma never gives.
 *
 * Sources: the official typings (`@figma/plugin-typings` 1.143.0, `plugin-api.d.ts`, cited by interface name), and
 * Figma's own errors. The recordings in `../test-fixtures` pin each behaviour to real FigJam.
 */

interface Rect {
	readonly x: number;
	readonly y: number;
	readonly width: number;
	readonly height: number;
}

type Transform = readonly [readonly [number, number, number], readonly [number, number, number]];

type ConnectorEnd =
	| { readonly endpointNodeId: string }
	| { readonly position: { readonly x: number; readonly y: number } };

type Fills = readonly { readonly type: string }[] | symbol;

/** One table cell: its text, and its size on the canvas when the test places notes on the table. */
export interface CellSpec {
	readonly text: string;
	readonly width?: number;
	readonly height?: number;
}

/** What a test says about a node. The fake adds every other member that Figma gives a node of this type. */
export interface NodeSpec {
	readonly id: string;
	readonly type: string;
	readonly name?: string;
	readonly visible?: boolean;
	/** SECTION only. */
	readonly sectionContentsHidden?: boolean;
	/** The types in `HOLDERS` only. */
	readonly children?: readonly NodeSpec[];
	/** TEXT only: the node's own text. */
	readonly characters?: string;
	/** STICKY, SHAPE_WITH_TEXT and CONNECTOR only: the text of its sublayer. */
	readonly text?: string;
	/** TABLE only: each row's cells. Every row has the same number of cells. */
	readonly cells?: readonly (readonly (string | CellSpec)[])[];
	readonly absoluteBoundingBox?: Rect | null;
	readonly absoluteTransform?: Transform;
	/** CONNECTOR only. */
	readonly connectorStart?: ConnectorEnd;
	readonly connectorEnd?: ConnectorEnd;
	/** Every type but those in `UNFILLED`. */
	readonly fills?: Fills;
	readonly pluginData?: Readonly<Record<string, string>>;
	/** Shared plugin data by namespace. Every plugin reads and writes it. */
	readonly sharedPluginData?: Readonly<Record<string, Readonly<Record<string, string>>>>;
	readonly relaunchData?: Readonly<Record<string, string>>;
	/** The node was deleted after the selection was read: `removed` is true, and every other member but `id` throws. */
	readonly removed?: boolean;
}

/**
 * A fake node: frozen, so an assignment to a read-only member throws, as in Figma. The method types take any `this`,
 * so that a fake fits each structural copy of a Figma node in the plugin. The fake itself refuses a call without its
 * node as `this`, as Figma does.
 */
export interface FakeNode {
	readonly id: string;
	readonly type: string;
	readonly name: string;
	readonly visible: boolean;
	/** `BaseNodeMixin.removed`. */
	readonly removed: boolean;
	readonly parent: FakeNode | null;
	readonly absoluteBoundingBox: Rect | null;
	readonly absoluteTransform: Transform;
	readonly sectionContentsHidden?: boolean;
	readonly children?: readonly FakeNode[];
	readonly characters?: string;
	readonly text?: { readonly characters: string };
	readonly numRows?: number;
	readonly numColumns?: number;
	readonly cellAt?: (this: unknown, row: number, column: number) => FakeCell;
	readonly connectorStart?: ConnectorEnd;
	readonly connectorEnd?: ConnectorEnd;
	readonly fills?: Fills;
	readonly getPluginData: (this: unknown, key: string) => string;
	readonly getPluginDataKeys: (this: unknown) => string[];
	readonly getSharedPluginData: (this: unknown, namespace: string, key: string) => string;
	readonly setSharedPluginData: (
		this: unknown,
		namespace: string,
		key: string,
		value: string,
	) => void;
	readonly getRelaunchData: (this: unknown) => Record<string, string>;
	readonly setRelaunchData: (this: unknown, data: Record<string, string>) => void;
}

/**
 * `TableCellNode` extends only `MinimalFillsMixin`: it has no `id`, no `visible`, and no plugin-data or relaunch
 * methods.
 */
export interface FakeCell {
	readonly type: "TABLE_CELL";
	readonly text: { readonly characters: string };
	readonly rowIndex: number;
	readonly columnIndex: number;
	readonly parent: FakeNode;
	readonly width: number;
	readonly height: number;
	readonly fills: Fills;
}

/**
 * The types that hold `children` (`ChildrenMixin`, directly or through `BaseFrameMixin`). A TABLE does not: its cells
 * come only from `cellAt`. Figma's REST API gives `children` to the same types, with CANVAS for PAGE.
 */
export const HOLDERS: ReadonlySet<string> = new Set([
	"PAGE",
	"SECTION",
	"GROUP",
	"FRAME",
	"COMPONENT",
	"COMPONENT_SET",
	"INSTANCE",
	"BOOLEAN_OPERATION",
]);
/** The types with a text sublayer: `StickyNode.text`, `ShapeWithTextNode.text` and `ConnectorNode.text`. */
export const SUBLAYERED: ReadonlySet<string> = new Set(["STICKY", "SHAPE_WITH_TEXT", "CONNECTOR"]);
/**
 * The FigJam types without `MinimalFillsMixin`: a connector draws a stroke, and a page, a group or a widget only
 * holds. A stamp has fills through `DefaultShapeMixin` and `GeometryMixin`.
 */
export const UNFILLED: ReadonlySet<string> = new Set(["PAGE", "CONNECTOR", "GROUP", "WIDGET"]);
const IDENTITY: Transform = [
	[1, 0, 0],
	[0, 1, 0],
];

/** Each spec field that only some types have, and whether a type has it. */
const ONLY: Readonly<Record<string, (type: string) => boolean>> = {
	sectionContentsHidden: (type) => type === "SECTION",
	children: (type) => HOLDERS.has(type),
	characters: (type) => type === "TEXT",
	text: (type) => SUBLAYERED.has(type),
	cells: (type) => type === "TABLE",
	connectorStart: (type) => type === "CONNECTOR",
	connectorEnd: (type) => type === "CONNECTOR",
	fills: (type) => !UNFILLED.has(type),
};

/**
 * Getters that throw under the manifest's `"documentAccess": "dynamic-page"`. `InstanceNode.mainComponent`: "this
 * property is **write-only**". `ComponentNode.instances`: "Accessing this property will throw an exception".
 */
const DYNAMIC_PAGE_GETTERS: Readonly<Record<string, { name: string; replacement: string }>> = {
	INSTANCE: { name: "mainComponent", replacement: "getMainComponentAsync" },
	COMPONENT: { name: "instances", replacement: "getInstancesAsync" },
};

/**
 * A method of the node that `owner` returns. Figma checks the receiver of every node method and throws "in cellAt:
 * Expected node, got undefined" when the method runs without its node as `this`. So a method taken off its node
 * fails in Figma, and it fails here.
 */
function methodOf<A extends unknown[], R>(
	owner: () => object | undefined,
	name: string,
	body: (...args: A) => R,
): (this: unknown, ...args: A) => R {
	return function call(this: unknown, ...args: A): R {
		const node = owner();
		if (node === undefined || this !== node) {
			throw new Error(`in ${name}: Expected node, got ${String(this)}`);
		}
		return body(...args);
	};
}

function refuseImpossible(spec: NodeSpec) {
	for (const [field, has] of Object.entries(ONLY)) {
		if (field in spec && !has(spec.type)) {
			throw new Error(`A ${spec.type} node has no ${field} in Figma: the fake refuses it`);
		}
	}
	const widths = new Set(spec.cells?.map((row) => row.length));
	if (spec.cells !== undefined && (spec.cells.length === 0 || widths.size !== 1 || widths.has(0))) {
		throw new Error(`Table ${spec.id}: every row needs the same number of cells, and at least one`);
	}
}

/**
 * `TableNode.cellAt`: "Must satisfy `0 <= rowIndex < numRows`", and the same for columns. Figma returns a new cell
 * on each call, so a test cannot rely on the identity of a cell.
 */
function tableMembers(
	cells: NonNullable<NodeSpec["cells"]>,
	self: () => FakeNode | undefined,
): Pick<FakeNode, "numRows" | "numColumns" | "cellAt"> {
	return {
		numRows: cells.length,
		numColumns: cells[0]?.length ?? 0,
		cellAt: methodOf(self, "cellAt", (row: number, column: number): FakeCell => {
			const cell = cells[row]?.[column];
			const table = self();
			if (
				cell === undefined ||
				table === undefined ||
				!Number.isInteger(row) ||
				!Number.isInteger(column)
			) {
				throw new Error(`in cellAt: no cell at row ${row}, column ${column}`);
			}
			const { text, width = 0, height = 0 } = typeof cell === "string" ? { text: cell } : cell;
			return Object.freeze({
				type: "TABLE_CELL",
				text: Object.freeze({ characters: text }),
				rowIndex: row,
				columnIndex: column,
				parent: table,
				width,
				height,
				fills: Object.freeze([]),
			});
		}),
	};
}

/** The members that only some types have, as plain values. */
function typeMembers(spec: NodeSpec, self: () => FakeNode | undefined): Partial<FakeNode> {
	const { type } = spec;
	return {
		...(type === "SECTION" ? { sectionContentsHidden: spec.sectionContentsHidden ?? false } : {}),
		...(type === "TEXT" ? { characters: spec.characters ?? "" } : {}),
		...(SUBLAYERED.has(type) ? { text: Object.freeze({ characters: spec.text ?? "" }) } : {}),
		...(spec.cells === undefined ? {} : tableMembers(spec.cells, self)),
		...(type === "CONNECTOR"
			? { connectorStart: spec.connectorStart, connectorEnd: spec.connectorEnd }
			: {}),
		...(UNFILLED.has(type) ? {} : { fills: spec.fills ?? Object.freeze([]) }),
	};
}

/** A deleted node, as Figma gives it: every member but `id` and `removed` throws. */
function removedNode(node: FakeNode): FakeNode {
	return new Proxy(node, {
		get(target, key, receiver) {
			if (key !== "id" && key !== "removed") {
				throw new Error(`The node with id "${target.id}" does not exist`);
			}
			return Reflect.get(target, key, receiver);
		},
	});
}

/** A fake FigJam node, with fakes of its children. Their `parent` is this node. */
export function figmaNode(spec: NodeSpec, parent: () => FakeNode | null = () => null): FakeNode {
	refuseImpossible(spec);
	// Called only after `self` is set below.
	const owner = (): FakeNode => self;
	const pluginData = { ...spec.pluginData };
	const shared = new Map(
		Object.entries(spec.sharedPluginData ?? {}).flatMap(([namespace, entries]) =>
			Object.entries(entries).map(([key, value]) => [JSON.stringify([namespace, key]), value]),
		),
	);
	let relaunchData = { ...spec.relaunchData };
	const node: FakeNode = {
		id: spec.id,
		type: spec.type,
		name: spec.name ?? "",
		visible: spec.visible ?? true,
		removed: spec.removed ?? false,
		get parent() {
			return parent();
		},
		absoluteBoundingBox: spec.absoluteBoundingBox ?? null,
		absoluteTransform: spec.absoluteTransform ?? IDENTITY,
		...typeMembers(spec, owner),
		// `PluginDataMixin` and `BaseNodeMixin`: every node but a table cell has these.
		getPluginData: methodOf(owner, "getPluginData", (key: string) => pluginData[key] ?? ""),
		getPluginDataKeys: methodOf(owner, "getPluginDataKeys", () => Object.keys(pluginData)),
		getSharedPluginData: methodOf(
			owner,
			"getSharedPluginData",
			(namespace: string, key: string) => shared.get(JSON.stringify([namespace, key])) ?? "",
		),
		// `PluginDataMixin`: an empty value removes the key.
		setSharedPluginData: methodOf(
			owner,
			"setSharedPluginData",
			(namespace: string, key: string, value: string) => {
				const entry = JSON.stringify([namespace, key]);
				if (value === "") {
					shared.delete(entry);
				} else {
					shared.set(entry, value);
				}
			},
		),
		getRelaunchData: methodOf(owner, "getRelaunchData", () => ({ ...relaunchData })),
		setRelaunchData: methodOf(owner, "setRelaunchData", (data: Record<string, string>) => {
			relaunchData = { ...data };
		}),
	};
	if (HOLDERS.has(spec.type)) {
		const children = Object.freeze((spec.children ?? []).map((child) => figmaNode(child, owner)));
		Object.defineProperty(node, "children", { get: () => children, enumerable: true });
	}
	const sync = DYNAMIC_PAGE_GETTERS[spec.type];
	if (sync !== undefined) {
		Object.defineProperty(node, sync.name, {
			get: () => {
				throw new Error(
					`in get_${sync.name}: Cannot call with documentAccess: dynamic-page. Use node.${sync.replacement} instead.`,
				);
			},
		});
	}
	Object.freeze(node);
	const self = spec.removed === true ? removedNode(node) : node;
	return self;
}
