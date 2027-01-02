/**
 * A component whose props carry a loading, error or empty state ships a story that sets each state it
 * can show (AGENTS.md § Hit every surface, UI states). The storybook-components skill owns the rule
 * (`rules/story-args-and-coverage.md` § Which states earn a story): which props carry a state, and
 * when a story covers it.
 *
 * The check reads declarations with Oxc, as the sibling gates do. On the component side, it follows a
 * props type through local aliases, interfaces, intersections, unions, generic arguments and relative
 * or aliased imports. It descends into a member only when the member is named `state` or `status`, so a
 * nested domain object cannot add a signal. Generated wire types are not read. On the story
 * side, it reads by the same rules what each exported story passes to the component: its args as
 * Storybook resolves them (the meta's args, then the story's own by top-level prop), and the JSX
 * attributes its `render` gives the component, in CSF 3 objects or in the objects that CSF 4's
 * `preview.meta`, `meta.story` and `extend` take. It follows the module constants and stories that a
 * story names or spreads.
 */
import { existsSync } from "node:fs";
import { readdir, readFile } from "node:fs/promises";
import path from "node:path";

import { parseSync } from "vite-plus";

import { asRecord, asString, isRecord } from "./lib/json.ts";

const REPO_ROOT = path.resolve(import.meta.dirname, "..");
const AREAS = "webapp/src/areas";
const MODULES = "webapp/src/modules";
const COMPONENT_TREES = ["webapp/src/components", "extension/src/components", AREAS, MODULES];

export const STATES = ["loading", "error", "empty"] as const;
export type State = (typeof STATES)[number];

/** The prop names that carry each state. */
const PROP_NAMES: Record<State, readonly string[]> = {
	loading: ["loading"],
	error: ["error", "isError"],
	empty: [],
};
const LITERALS: Record<State, readonly string[]> = {
	loading: ["loading"],
	error: ["error", "failed"],
	empty: ["empty"],
};
/** Utility types whose first argument's members become the props. */
const PROPS_UTILITIES = new Set(["Partial", "Required", "Readonly", "Pick", "Omit", "NonNullable"]);
/** One marker object per type node, for the visit inside a state member. */
const stateVisits = new WeakMap<object, object>();
function stateVisit(type: object): object {
	let marker = stateVisits.get(type);
	if (marker === undefined) {
		marker = {};
		stateVisits.set(type, marker);
	}
	return marker;
}
/** A member that ends in `Error`, such as `serverError`, carries an error state too. */
const ERROR_MEMBER = /^[a-z]+Error$/u;
/** Members whose type is a state, so a nested domain object cannot add a signal. */
const STATE_MEMBERS = new Set(["state", "status"]);

type Node = Record<string, unknown>;
interface Module {
	src: Node;
	types: Map<string, Node>;
	imports: Map<string, string>;
}

const node = (value: unknown): Node | undefined => (isRecord(value) ? value : undefined);
const list = (value: unknown): readonly Node[] =>
	Array.isArray(value) ? value.filter(isRecord) : [];
const nameOf = (value: unknown): string | undefined => {
	const identifier = node(value);
	return identifier?.type === "Identifier" && typeof identifier.name === "string"
		? identifier.name
		: undefined;
};
/** The name of a JSX identifier, or undefined for a member or namespaced name. */
const jsxNameOf = (value: unknown): string | undefined => {
	const name = node(value)?.name;
	return typeof name === "string" ? name : undefined;
};

/** The repository-relative file a module specifier names, or undefined for a package or wire type. */
async function resolveImport(
	from: string,
	specifier: string,
	exists: (file: string) => Promise<boolean>,
): Promise<string | undefined> {
	let base: string;
	const extension = from.startsWith("extension/");
	if (extension && specifier.startsWith("~/") && !specifier.startsWith("~/api/")) {
		base = path.posix.join("extension/src", specifier.slice(2));
	} else if (
		specifier.startsWith("@/") &&
		(extension ? /^@\/(?:components|lib)\//u.test(specifier) : !specifier.startsWith("@/api/"))
	) {
		base = path.posix.join("webapp/src", specifier.slice(2));
	} else if (specifier.startsWith(".")) {
		base = path.posix.join(path.posix.dirname(from), specifier);
	} else {
		return undefined;
	}
	for (const candidate of [`${base}.ts`, `${base}.tsx`, `${base}/index.ts`, `${base}/index.tsx`]) {
		if (await exists(candidate)) {
			return candidate;
		}
	}
	return undefined;
}

class Program {
	readonly #modules = new Map<string, Module | undefined>();
	readonly #root: string;

	constructor(root: string) {
		this.#root = root;
	}

	async exists(file: string): Promise<boolean> {
		return (await this.module(file)) !== undefined;
	}

	async module(file: string): Promise<Module | undefined> {
		if (this.#modules.has(file)) {
			return this.#modules.get(file);
		}
		let source: string;
		try {
			source = await readFile(path.join(this.#root, file), "utf8");
		} catch {
			this.#modules.set(file, undefined);
			return undefined;
		}
		const parsed = parseSync(file, source);
		if (parsed.errors.length > 0) {
			throw new Error(
				`${file}: cannot parse source: ${parsed.errors.map((error) => error.message).join("; ")}`,
			);
		}
		const program = asRecord(parsed.program, `${file} program`);
		const types = new Map<string, Node>();
		const imports = new Map<string, string>();
		const pending: { local: string; specifier: string }[] = [];
		for (const statement of list(program.body)) {
			const declaration = node(statement.declaration) ?? statement;
			const name = nameOf(declaration.id);
			if (
				name !== undefined &&
				(declaration.type === "TSInterfaceDeclaration" ||
					declaration.type === "TSTypeAliasDeclaration")
			) {
				types.set(name, declaration);
			}
			if (
				statement.type === "ImportDeclaration" &&
				typeof node(statement.source)?.value === "string"
			) {
				const specifier = asString(node(statement.source)?.value, `${file} import source`);
				for (const item of list(statement.specifiers)) {
					const local = nameOf(item.local);
					if (item.type === "ImportSpecifier" && local !== undefined) {
						pending.push({ local, specifier });
					}
				}
			}
		}
		const module: Module = { src: program, types, imports };
		this.#modules.set(file, module);
		for (const { local, specifier } of pending) {
			const target = await resolveImport(file, specifier, async (candidate) =>
				this.exists(candidate),
			);
			if (target !== undefined) {
				imports.set(local, target);
			}
		}
		return module;
	}

	/** The states that a type's declarations name, following references where they resolve. */
	async signals(
		type: unknown,
		module: Module,
		found: Set<State>,
		seen: Set<unknown>,
		inState = false,
	): Promise<void> {
		const current = node(type);
		if (current === undefined) {
			return;
		}
		// A type is read once outside a state member and once inside one: only inside does a literal count.
		const visit = inState ? stateVisit(current) : current;
		if (seen.has(visit)) {
			return;
		}
		seen.add(visit);
		switch (current.type) {
			case "TSTypeAnnotation":
			case "TSTypeAliasDeclaration": {
				await this.signals(current.typeAnnotation, module, found, seen, inState);
				break;
			}
			case "TSIndexedAccessType": {
				await this.signals(current.objectType, module, found, seen, inState);
				break;
			}
			case "TSUnionType":
			case "TSIntersectionType": {
				for (const member of list(current.types)) {
					await this.signals(member, module, found, seen, inState);
				}
				break;
			}
			case "TSLiteralType": {
				if (inState) {
					literalStates(node(current.literal)?.value, found);
				}
				break;
			}
			case "TSTypeLiteral": {
				await this.members(list(current.members), module, found, seen);
				break;
			}
			case "TSInterfaceDeclaration": {
				await this.members(list(node(current.body)?.body), module, found, seen);
				for (const parent of list(current.extends)) {
					await this.reference(parent.expression, parent.typeArguments, module, found, seen);
				}
				break;
			}
			case "TSTypeReference": {
				await this.reference(current.typeName, current.typeArguments, module, found, seen, inState);
				break;
			}
			default:
		}
	}

	async members(
		members: readonly Node[],
		module: Module,
		found: Set<State>,
		seen: Set<unknown>,
	): Promise<void> {
		for (const member of members) {
			const name = nameOf(member.key);
			if (member.type !== "TSPropertySignature" || name === undefined) {
				continue;
			}
			for (const state of STATES) {
				if (PROP_NAMES[state].includes(name) || (state === "error" && ERROR_MEMBER.test(name))) {
					found.add(state);
				}
			}
			if (STATE_MEMBERS.has(name)) {
				await this.signals(member.typeAnnotation, module, found, seen, true);
			}
		}
	}

	async reference(
		name: unknown,
		typeArguments: unknown,
		module: Module,
		found: Set<State>,
		seen: Set<unknown>,
		inState = false,
	): Promise<void> {
		const identifier = nameOf(name);
		const args = list(node(typeArguments)?.params);
		if ((identifier === "Exclude" || identifier === "Extract") && args.length === 2) {
			// Exclude drops the states its second argument names, Extract keeps only those.
			const from = new Set<State>();
			const by = new Set<State>();
			await this.signals(args[0], module, from, new Set(), inState);
			await this.signals(args[1], module, by, new Set(), inState);
			for (const state of from) {
				if (by.has(state) === (identifier === "Extract")) {
					found.add(state);
				}
			}
			return;
		}
		// A props utility passes its first argument's members through. Other type arguments matter only
		// inside a state member: `ListProps<Row>` must not read a domain `Row` as props.
		if (identifier !== undefined && PROPS_UTILITIES.has(identifier)) {
			await this.signals(args[0], module, found, seen, inState);
		} else if (inState) {
			for (const argument of args) {
				await this.signals(argument, module, found, seen, inState);
			}
		}
		if (identifier === undefined) {
			return;
		}
		const local = module.types.get(identifier);
		if (local !== undefined) {
			await this.signals(local, module, found, seen, inState);
			return;
		}
		const target = module.imports.get(identifier);
		const imported = target === undefined ? undefined : await this.module(target);
		const declaration = imported?.types.get(identifier);
		if (imported !== undefined && declaration !== undefined) {
			await this.signals(declaration, imported, found, seen, inState);
		}
	}

	/** Union of the states carried by every exported component's props in a file. */
	async componentSignals(file: string): Promise<ReadonlySet<State>> {
		const module = await this.module(file);
		const found = new Set<State>();
		if (module === undefined) {
			return found;
		}
		for (const statement of list(module.src.body)) {
			if (statement.type !== "ExportNamedDeclaration") {
				continue;
			}
			for (const component of exportedComponents(node(statement.declaration))) {
				const props = node(list(component.params)[0]);
				await this.signals(props?.typeAnnotation, module, found, new Set());
			}
		}
		return found;
	}
}

/** The states that a string literal inside a `state` or `status` member names. */
function literalStates(value: unknown, found: Set<State>): void {
	if (typeof value !== "string") {
		return;
	}
	for (const state of STATES) {
		if (LITERALS[state].includes(value)) {
			found.add(state);
		}
	}
}

/** Function declarations and `const X = (props) => …` (also through `memo` and `forwardRef`). */
function exportedComponents(declaration: Node | undefined): readonly Node[] {
	if (declaration === undefined) {
		return [];
	}
	const isFunction = (value: Node): boolean =>
		value.type === "FunctionDeclaration" ||
		value.type === "FunctionExpression" ||
		value.type === "ArrowFunctionExpression";
	if (declaration.type === "FunctionDeclaration") {
		return /^[A-Z]/u.test(nameOf(declaration.id) ?? "") ? [declaration] : [];
	}
	if (declaration.type !== "VariableDeclaration") {
		return [];
	}
	return list(declaration.declarations).flatMap((declarator) => {
		if (!/^[A-Z]/u.test(nameOf(declarator.id) ?? "")) {
			return [];
		}
		const init = node(declarator.init);
		if (init === undefined) {
			return [];
		}
		return isFunction(init) ? [init] : list(init.arguments).filter(isFunction);
	});
}

/** A value that sets a state: anything but `false`, `null`, `undefined` and an absent value. */
function setsValue(value: Node | undefined): boolean {
	if (value === undefined) {
		return false;
	}
	if (value.type === "Literal") {
		return value.value !== false && value.value !== null;
	}
	return !(value.type === "Identifier" && value.name === "undefined");
}

/** The state that one property or JSX attribute of a story sets, by the rules that read the props. */
function stateOf(name: string, value: Node | undefined, attribute: boolean): State | undefined {
	// A bare JSX attribute (`<Table loading />`) is `true`.
	const bare = attribute && value === undefined;
	if (PROP_NAMES.loading.includes(name)) {
		return bare || (value?.type === "Literal" && value.value === true) ? "loading" : undefined;
	}
	if (PROP_NAMES.error.includes(name) || ERROR_MEMBER.test(name)) {
		return bare || setsValue(value) ? "error" : undefined;
	}
	if (STATE_MEMBERS.has(name) && value?.type === "Literal" && typeof value.value === "string") {
		return STATES.find((state) => LITERALS[state].includes(String(value.value)));
	}
	return undefined;
}

/** The expression under a `satisfies`, `as` or parentheses. */
function unwrap(value: Node | undefined): Node | undefined {
	let current = value;
	while (
		current?.type === "TSSatisfiesExpression" ||
		current?.type === "TSAsExpression" ||
		current?.type === "ParenthesizedExpression"
	) {
		current = node(current.expression);
	}
	return current;
}

/** The module constant that an expression names: `LOADING_ARGS`, or `Loading` in `Loading.args`. */
function referenceOf(value: Node | undefined): string | undefined {
	const current = unwrap(value);
	if (current?.type === "MemberExpression") {
		return referenceOf(node(current.object));
	}
	return nameOf(current);
}

/** The name of a property key, or undefined for a computed key. */
function keyOf(property: Node): string | undefined {
	const key = node(property.key);
	return nameOf(key) ?? (typeof key?.value === "string" ? key.value : undefined);
}

/** A story's args by top-level prop: the states that each value carries, empty for none. */
type Args = ReadonlyMap<string, ReadonlySet<State>>;
/** What a story sets: its own args, and the states its `render` passes to the component. */
interface Story {
	args: Args | undefined;
	render: ReadonlySet<State> | undefined;
}
const NO_STORY: Story = { args: undefined, render: undefined };

/** Storybook merges args by top-level key: a later layer replaces a prop, never merges into it. */
const mergeArgs = (...layers: readonly (Args | undefined)[]): Args =>
	new Map(layers.flatMap((layer) => [...(layer ?? [])]));

function addAll(target: Set<State>, ...sources: readonly Iterable<State>[]): void {
	for (const source of sources) {
		for (const state of source) {
			target.add(state);
		}
	}
}

/** The module constants of a story file, the exported ones in source order, and the meta's name. */
function declarations(body: readonly Node[]) {
	const inits = new Map<string, Node>();
	const exported: string[] = [];
	let meta: string | undefined;
	for (const statement of body) {
		if (statement.type === "ExportDefaultDeclaration") {
			meta = nameOf(statement.declaration) ?? meta;
			continue;
		}
		const declared =
			statement.type === "ExportNamedDeclaration" ? node(statement.declaration) : statement;
		for (const declarator of declared?.type === "VariableDeclaration"
			? list(declared.declarations)
			: []) {
			const name = nameOf(declarator.id);
			const init = node(declarator.init);
			if (name === undefined || init === undefined) {
				continue;
			}
			inits.set(name, init);
			const callee = node(unwrap(init)?.callee);
			if (callee?.type === "MemberExpression" && nameOf(callee.property) === "meta") {
				meta = name;
			} else if (statement.type === "ExportNamedDeclaration") {
				exported.push(name);
			}
		}
	}
	meta ??= inits.has("meta") ? "meta" : undefined;
	return { inits, exported: exported.filter((name) => name !== meta), meta };
}

/**
 * The states that each exported story of one story file renders the component with, resolved as
 * Storybook resolves them: the meta's args, then the story's own by top-level key (`prepareStory`),
 * the story's `render` or else the meta's, and `extend` merges the same way. So a meta default counts
 * only for a story that lets it stand. A story's name, its `play`, its `argTypes` and the data it
 * passes to child parts decide nothing.
 */
function exportedStoryStates(
	body: readonly Node[],
	components: ReadonlySet<string>,
): ReadonlySet<State>[] {
	const { inits, exported, meta } = declarations(body);
	const stories = new Map<string, Story>();
	const constants = new Map<string, Args>();

	/** The module constant `name` read as a story. A cycle reads as no story. */
	const story = (name: string | undefined): Story => {
		if (name === undefined) {
			return NO_STORY;
		}
		const known = stories.get(name);
		if (known !== undefined) {
			return known;
		}
		stories.set(name, NO_STORY);
		const resolved = storyOf(inits.get(name));
		stories.set(name, resolved);
		return resolved;
	};

	/** The module constant `name` read as props, as `args: LOADING_ARGS` passes it. */
	const propsOf = (name: string): Args => {
		const known = constants.get(name);
		if (known !== undefined) {
			return known;
		}
		constants.set(name, new Map());
		const props = argsOf(inits.get(name));
		constants.set(name, props);
		return props;
	};

	/** A CSF 4 factory call: `meta.story(…)`, `preview.meta(…)`, or `Story.extend(…)`. */
	const callStory = (call: Node): Story => {
		const callee = node(call.callee);
		const method = callee?.type === "MemberExpression" ? nameOf(callee.property) : undefined;
		const input = storyOf(list(call.arguments)[0]);
		if (method === "extend") {
			const base = story(referenceOf(node(callee?.object)));
			return { args: mergeArgs(base.args, input.args), render: input.render ?? base.render };
		}
		return method === "story" || method === "meta" ? input : NO_STORY;
	};

	/** A story object: a spread copies another story's `args` and `render`, a later key replaces them. */
	const objectStory = (object: Node): Story => {
		let { args, render } = NO_STORY;
		for (const property of list(object.properties)) {
			if (property.type === "SpreadElement") {
				const spread = story(referenceOf(node(property.argument)));
				args = spread.args ?? args;
				render = spread.render ?? render;
			} else if (keyOf(property) === "args") {
				args = argsOf(node(property.value));
			} else if (keyOf(property) === "render") {
				render = renderStates(property.value);
			}
		}
		return { args, render };
	};

	const storyOf = (value: Node | undefined): Story => {
		const current = unwrap(value);
		if (current?.type === "CallExpression") {
			return callStory(current);
		}
		return current?.type === "ObjectExpression"
			? objectStory(current)
			: story(referenceOf(current));
	};

	/**
	 * The props that one value passes, by top-level key, in source order. A spread passes the props
	 * of the constant it names, or the args of the story whose `args` it names.
	 */
	const argsOf = (value: Node | undefined): Args => {
		const current = unwrap(value);
		if (current?.type !== "ObjectExpression") {
			return referenced(current);
		}
		const args = new Map<string, ReadonlySet<State>>();
		for (const property of list(current.properties)) {
			const key = keyOf(property);
			if (property.type === "SpreadElement") {
				for (const [spreadKey, states] of referenced(node(property.argument))) {
					args.set(spreadKey, states);
				}
			} else if (key !== undefined) {
				args.set(key, valueStates(key, unwrap(node(property.value)), false));
			}
		}
		return args;
	};

	/** The props that a reference passes: `Loading.args` (or `Loading.input.args`), or a constant. */
	const referenced = (value: Node | undefined): Args => {
		const current = unwrap(value);
		const name = referenceOf(current);
		if (name === undefined) {
			return new Map();
		}
		if (current?.type === "MemberExpression" && nameOf(current.property) === "args") {
			return story(name).args ?? new Map();
		}
		return propsOf(name);
	};

	/**
	 * The states that one prop sets, by the rules that read the props: the prop itself, and the keys
	 * inside a `state` or `status` member. A child part's data, nested under any other key, sets nothing.
	 */
	const valueStates = (
		name: string,
		value: Node | undefined,
		attribute: boolean,
	): ReadonlySet<State> => {
		const states = new Set<State>();
		const state = stateOf(name, value, attribute);
		if (state !== undefined) {
			states.add(state);
		}
		if (STATE_MEMBERS.has(name) && value !== undefined) {
			addAll(states, ...argsOf(value).values());
		}
		return states;
	};

	/** The states that one JSX attribute or spread passes to a component under test. */
	const attributeStates = (attribute: Node): readonly ReadonlySet<State>[] => {
		if (attribute.type === "JSXSpreadAttribute") {
			return [...referenced(node(attribute.argument)).values()];
		}
		const name = jsxNameOf(attribute.name);
		const raw = node(attribute.value);
		const expression = raw?.type === "JSXExpressionContainer" ? unwrap(node(raw.expression)) : raw;
		return name === undefined ? [] : [valueStates(name, expression, true)];
	};

	/** The states that `render` passes to the components of the file under test, as JSX attributes. */
	const renderStates = (value: unknown, found = new Set<State>()): Set<State> => {
		const current = node(value);
		if (Array.isArray(value)) {
			for (const child of value) {
				renderStates(child, found);
			}
		} else if (current !== undefined) {
			if (current.type === "JSXOpeningElement" && components.has(jsxNameOf(current.name) ?? "")) {
				addAll(found, ...list(current.attributes).flatMap(attributeStates));
			}
			for (const [key, child] of Object.entries(current)) {
				if (key !== "type" && key !== "start" && key !== "end") {
					renderStates(child, found);
				}
			}
		}
		return found;
	};

	// A story without its own `render` renders through the meta's (`story.render || meta.render`).
	const base = meta === undefined ? NO_STORY : story(meta);
	return exported.map((name) => {
		const { args, render } = story(name);
		const states = new Set(render ?? base.render);
		addAll(states, ...mergeArgs(base.args, args).values());
		return states;
	});
}

/** The states that the exported stories render the component with, each with the meta's args. */
async function storyStates(storyFile: string, program: Program): Promise<ReadonlySet<State>> {
	const module = await program.module(storyFile);
	// The components under test: the file's namesake and whatever else the story imports from it.
	const componentFile = storyFile.replace(/\.stories\.tsx$/u, ".tsx");
	const components = new Set([path.posix.basename(componentFile, ".tsx")]);
	for (const [local, target] of module?.imports ?? []) {
		if (target === componentFile) {
			components.add(local);
		}
	}
	return new Set(exportedStoryStates(list(module?.src.body), components).flatMap((s) => [...s]));
}

async function componentFiles(root: string, tree: string): Promise<string[]> {
	// The first area creates this tree. Every other tree must exist.
	if ((tree === AREAS || tree === MODULES) && !existsSync(path.join(root, tree))) {
		return [];
	}
	const entries = await readdir(path.join(root, tree), {
		recursive: true,
		withFileTypes: true,
	});
	return entries
		.filter((entry) => entry.isFile() && /^[A-Z][^.]*\.tsx$/u.test(entry.name))
		.map((entry) =>
			path.relative(root, path.join(entry.parentPath, entry.name)).split(path.sep).join("/"),
		)
		.filter((file) => !file.startsWith("webapp/src/components/ui/"));
}

export interface Measurement {
	/** Data-region components: the states their props carry. */
	regions: ReadonlyMap<string, ReadonlySet<State>>;
	/** The carried states that no sibling story sets. A component with none left is absent. */
	missing: ReadonlyMap<string, readonly State[]>;
}

export async function measure(root: string): Promise<Measurement> {
	const trees = await Promise.all(COMPONENT_TREES.map(async (tree) => componentFiles(root, tree)));
	const files = trees.flat().toSorted();
	if (files.length === 0) {
		throw new Error(
			`No component files found under ${COMPONENT_TREES.join(", ")} — this check would pass unchecked.`,
		);
	}
	const program = new Program(root);
	const regions = new Map<string, ReadonlySet<State>>();
	const missing = new Map<string, readonly State[]>();
	for (const file of files) {
		const carried = await program.componentSignals(file);
		if (carried.size === 0) {
			continue;
		}
		regions.set(file, carried);
		const covered = await storyStates(file.replace(/\.tsx$/u, ".stories.tsx"), program);
		const absent = STATES.filter((state) => carried.has(state) && !covered.has(state));
		if (absent.length > 0) {
			missing.set(file, absent);
		}
	}
	return { regions, missing };
}

if (import.meta.main) {
	const { regions, missing } = await measure(REPO_ROOT);
	if (regions.size === 0) {
		console.error("No data-region components found — this check would pass unchecked.");
		process.exit(1);
	}
	if (missing.size > 0) {
		console.error(
			"A component whose props carry a loading, error, or empty state needs a sibling story for it:\n",
		);
		for (const [file, states] of missing) {
			const stories = states.map((state) => `${state === "error" ? "an" : "a"} ${state} story`);
			console.error(`  ${file}: add ${stories.join(" and ")}.`);
		}
		process.exit(1);
	}
	console.log(
		`check-story-states: ${regions.size} data-region components, every state has a story.`,
	);
}
