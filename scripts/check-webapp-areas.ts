/** Routes and integration fixtures compose areas. Shared code cannot import a product area. */
import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { type ESTree, parseSync, Visitor } from "vite-plus";
// oxlint-disable-next-line import/no-relative-parent-imports -- The web app owns the names of its areas and pattern groups.
import { patternGroups, productAreas } from "../webapp/src/stories/story-groups.ts";
import { BASELINE_DIRECTORY, storeEntry } from "./lib/architecture-baselines.ts";
import { ratchetProblems } from "./lib/debt-ratchet.ts";

const SOURCE = "webapp/src";
const architecture = path.resolve(import.meta.dirname, "..", BASELINE_DIRECTORY);
const partsByArea = new Map<string, Set<string>>();
const domains = new Set<string>();
const allowedModules = new Map<string, Set<string>>();
for (const line of readFileSync(path.join(architecture, "target-modules.tsv"), "utf8").split(
	/\r?\n/u,
)) {
	const [kind, name, folders, shared] = line.split("\t");
	if (kind === "# server" && name && shared) {
		allowedModules.set(name, new Set(shared.split(" ")));
	}
	if (
		kind !== "# web" ||
		name === undefined ||
		folders === undefined ||
		shared === undefined ||
		name === "module"
	) {
		continue;
	}
	partsByArea.set(name, new Set(folders.split(" ")));
	if (shared !== "-") {
		for (const folder of shared.split(" ")) {
			if (domains.has(folder)) {
				throw new Error(`Two owners for domain/${folder}`);
			}
			domains.add(folder);
		}
	}
}
const areas = new Set(productAreas.map(({ id }) => id));
if (areas.symmetricDifference(new Set(partsByArea.keys())).size > 0) {
	throw new Error("The Storybook areas and target-modules.tsv must agree.");
}

const level = new Map(
	[
		["api", "lib", "runtime", "hooks"],
		["components"],
		["domain"],
		["integrations"],
		["areas", "modules", "site"],
		["app", "routes"],
	].flatMap((layer, rank) => layer.map((tree) => [tree, rank] as const)),
);
const TREES = [...level.keys()];
const exampleFile = /\.(?:test|stories|spec)\.tsx?$/u;

const byKind = new Set([
	"hooks",
	"lib",
	"vocabulary",
	"admin",
	"components",
	"pages",
	"tests",
	"stories",
	"api",
]);
const moduleRoute = /^modules\/.+\.route\.tsx?$/u;

function placement(file: string) {
	const [tree, owner = "", part = "", child] = file.split("/");
	if (tree === "modules") {
		if (part === "routes.ts" && !child && partsByArea.has(owner)) return null;
		if (!child || !partsByArea.get(owner)?.has(part)) return `${file} has no module part`;
		if (
			file
				.split("/")
				.slice(3, -1)
				.some((folder) => byKind.has(folder))
		) {
			return `${file} groups files by kind`;
		}
	}
	if (tree === "areas" && (child === undefined || partsByArea.get(owner)?.has(part) !== true)) {
		return `${file} has no area part`;
	}
	if (tree === "domain" && (!domains.has(owner) || !part)) {
		return `${file} has no domain owner`;
	}
	if (tree === "integrations" && !part) {
		return `${file} has no tool`;
	}
	return null;
}

const connectionControl =
	/^integrations\/[^/]+\/(?:setup\.ts$|connections\/|components\/FileSelection\.tsx$)/u;

function wrongLayer(from: string, to: string) {
	const [source = "", owner] = from.split("/");
	const [target = "", other] = to.split("/");
	if (source === "integrations" && target === "integrations") {
		return owner !== other;
	}
	if (source === "areas" && target === "integrations") {
		return !from.startsWith("areas/context/connections/") || !connectionControl.test(to);
	}
	if (source === "components" && target === "api") {
		return true;
	}
	if (source === "areas" && target === "site") {
		return true;
	}
	if (source === "routes" && target === "integrations") {
		return true;
	}
	return (level.get(source) ?? 0) < (level.get(target) ?? 0);
}

/** Adapter entry points can defer their views. Eager imports would load them with the registry. */
function eagerView(from: string, to: string) {
	return (
		!to.endsWith("/components/Mark.tsx") &&
		/^integrations\/[^/]+\/(?:integration|tool)\.ts$/u.test(from) &&
		/^(?:integrations\/[^/]+\/(?:components|items)\/|domain\/integrations\/(?:artwork|registry)\.ts$)/u.test(
			to,
		)
	);
}

const lookups = new Map([
	["tools", "tool"],
	["registry", "integration"],
	["artwork", "artwork"],
	["guidance", "guidance"],
	["conversation", "conversation-source"],
	["login", "login"],
	["setup", "setup"],
	["structure-tree", "people"],
	["reads", "people-reads"],
	["tool-navigation", "membership"],
]);

function globViolations(from: string, program: ESTree.Program, source: string) {
	const errors: string[] = [];
	if (!source.includes("glob")) {
		return errors;
	}
	new Visitor({
		CallExpression({ callee, arguments: args }) {
			if (
				callee.type !== "MemberExpression" ||
				callee.object.type !== "MetaProperty" ||
				callee.property.type !== "Identifier" ||
				callee.property.name !== "glob"
			) {
				return;
			}
			const [request, options] = args;
			const glob = request?.type === "Literal" ? request.value : undefined;
			const lookup = /^domain\/integrations\/(?<name>[\w-]+)\.ts$/u.exec(from)?.groups?.name ?? "";
			const eager =
				options?.type === "ObjectExpression" &&
				options.properties.some(
					(field) =>
						field.type === "Property" &&
						field.key.type === "Identifier" &&
						field.key.name === "eager" &&
						field.value.type === "Literal" &&
						field.value.value === true,
				);
			const file = lookup === "artwork" && eager ? "tool" : lookups.get(lookup);
			if (
				file === undefined ||
				glob !== `../../integrations/*/${file}.ts` ||
				(file === "artwork") === eager
			) {
				errors.push(`${from} has an invalid tool lookup`);
			}
		},
	}).visit(program);
	return errors;
}

// Match the same declaration glob as domain/integrations/tools.ts. The directory, display
// name and wire value can differ. Read literals without executing web app code.
function integrationTools(dir: string, files: ReadonlySet<string>) {
	const folders = new Set<string>();
	const keys = new Set<string>();
	const names = new Set<string>();
	for (const file of files) {
		const folder = /^integrations\/(?<folder>[^/]+)\/tool\.ts$/u.exec(file)?.groups?.folder;
		if (folder === undefined) {
			continue;
		}
		folders.add(folder);
		keys.add(folder.toUpperCase());
		names.add(folder.toLowerCase());
		const { program } = parseSync(file, readFileSync(path.join(dir, file), "utf8"));
		new Visitor({
			ObjectExpression({ properties }) {
				const fields = properties.filter((field) => field.type === "Property");
				if (!fields.some(({ key }) => key.type === "Identifier" && key.name === "provider")) {
					return;
				}
				for (const { key, value } of fields) {
					if (
						key.type !== "Identifier" ||
						value.type !== "Literal" ||
						typeof value.value !== "string"
					) {
						continue;
					}
					if (key.name === "provider") {
						keys.add(value.value.toUpperCase());
					}
					if (key.name === "name") {
						names.add(value.value.toLowerCase());
					}
				}
			},
		}).visit(program);
	}
	return { folders, keys, names };
}

type Tools = ReturnType<typeof integrationTools>;

function toolOf(file: string, tools: Tools) {
	const [tree, folder] = file.split("/");
	return tree === "integrations" && folder !== undefined && tools.folders.has(folder)
		? folder
		: undefined;
}

/** The presentation rule distinguishes work items from connection management. */
function parts(file: string) {
	const [tree, first = "", second = "", ...rest] = file.split("/");
	return tree === "areas" && first === "context" && rest.length > 0
		? [tree, `${first}/${second}`, ...rest]
		: file.split("/");
}

// These trees compose work from multiple tools. Connection management, account
// processing, operations and project links have their own provider-specific contracts.
function sharedPresentation(file: string) {
	if (/(?:^|[/.-])(?:stories|test|spec|fixtures?|gen)(?:[/.]|$)|-examples\.tsx?$/u.test(file)) {
		return false;
	}
	const [tree, area, ...folders] = parts(file);
	const [feature, admin] =
		area === "organizations" &&
		["organization", "workspaces", "membership"].includes(folders[0] ?? "")
			? folders.slice(1)
			: folders;
	if (tree === "areas") {
		if (area === "organizations") {
			if (feature === "admin") {
				return admin === "onboarding" || admin === "members" || admin === "teams";
			}
			if (feature !== "create-workspace") {
				return true;
			}
		}
		if (area === "context/connections" || area === "accounts" || feature === "create-workspace") {
			return /(?:Search|Picker|Selector|Choice|OverviewCard|WorkspacePage)\.tsx$/u.test(file);
		}
		return ["context/items", "mentoring", "profile", "reviews", "evaluation", "learning"].includes(
			area ?? "",
		);
	}
	if (tree === "routes") {
		return !/^routes\/(?:-settings\/|[^/]+\.installations\.|_authenticated\/(?:admin\.(?!(?:catalog|practice|reviews|usage|work))|workspaces\/new\/|w\/[^/]+\/admin\/integrations\/))/u.test(
			file,
		);
	}
	return /^(?:integrations|domain|lib|components|site\/landing|app\/shell\/commands)\//u.test(file);
}

function breaksIntegrationBoundary(from: string, to: string, tools: Tools, shared: boolean) {
	if (!to.startsWith("integrations/")) {
		return false;
	}
	if (from.startsWith("components/") || from.startsWith("lib/")) {
		return true;
	}
	const target = toolOf(to, tools);
	const origin = toolOf(from, tools);
	return target !== undefined && (origin === undefined ? shared : origin !== target);
}
const layers = new Set(["brand", "design-system", "figma", "icons", "patterns", "ui"]);

/** Shared components sit in a known layer, and a pattern in a known group. */
function checkLayer(file: string) {
	const [, layer, ...rest] = file.split("/");
	if (layer === undefined || !layers.has(layer) || rest.length === 0) {
		throw new Error(`${SOURCE}/${file}: unknown component layer "${layer ?? ""}".`);
	}
	const group = rest[0] ?? "";
	if (
		layer === "patterns" &&
		(rest.length < 2 || group === "practice-vocabulary" || !Object.hasOwn(patternGroups, group))
	) {
		throw new Error(`${SOURCE}/${file}: unknown pattern group "${group}".`);
	}
}

/** Use the module and its part for import and cycle checks. */
function ownerOf(file: string) {
	const [tree, area, ...rest] = file.split("/");
	if (tree === "components") {
		checkLayer(file);
	}
	if (tree !== "areas") {
		return { area: "base" };
	}
	if (area === undefined || !areas.has(area) || rest.length === 0) {
		throw new Error(`${SOURCE}/${file}: unknown product area "${area ?? ""}".`);
	}
	const folders = rest.slice(0, -1);
	if (folders.length === 0 || folders[0] === "hooks" || folders[0] === "lib") {
		return { area };
	}
	return { area, folder: [area, ...folders.slice(0, folders[0] === "admin" ? 2 : 1)].join("/") };
}

function checkPresentation(file: string, source: string, program: ESTree.Program, tools: Tools) {
	const errors = new Set<string>();
	let skipUntil = 0;
	function report(start: number, rule: string) {
		if (start < skipUntil) {
			return;
		}
		errors.add(`${file}:${source.slice(0, start).split("\n").length} ${rule}`);
	}
	function text(start: number, value: string | null) {
		if (value === null) {
			return;
		}
		for (const word of value.matchAll(/(?<![\w/.-])[A-Z][a-zA-Z0-9]*(?![\w/-]|\.\w)/gu)) {
			if (tools.names.has(word[0].toLowerCase()) && word[0] !== word[0].toUpperCase()) {
				report(start + word.index, "tool name");
			}
		}
	}
	function branch(node: ESTree.Node | null | undefined) {
		if (!node) {
			return;
		}
		if (node.type === "MemberExpression") {
			branch(node.property);
			return;
		}
		if (node.type === "TemplateLiteral" && node.quasis.length === 1) {
			const key = node.quasis[0]?.value.cooked;
			if (key != null && tools.keys.has(key.toUpperCase())) {
				report(node.start, "tool branch or map");
			}
			return;
		}
		if (node.type !== "Literal" && node.type !== "Identifier") {
			return;
		}
		const key = node.type === "Literal" ? node.value : node.name;
		if (typeof key === "string" && tools.keys.has(key.toUpperCase())) {
			report(node.start, "tool branch or map");
		}
	}
	function mark({ name, start }: { name: string; start: number }) {
		const tool =
			/^(?<tool>.+?)(?:Icon|Logo|Mark)$/iu.exec(name)?.groups?.tool ??
			/^(?:si|Fa|Si)(?<tool>[A-Z].+)$/u.exec(name)?.groups?.tool;
		if (tool !== undefined && tools.names.has(tool.toLowerCase())) {
			report(start, "tool mark");
		}
	}
	new Visitor({
		JSXElement({ openingElement, end }) {
			// A link to the project repository identifies the host of this project.
			if (
				openingElement.attributes.some(
					(attribute) =>
						attribute.type === "JSXAttribute" &&
						attribute.name.name === "href" &&
						attribute.value?.type === "JSXExpressionContainer" &&
						attribute.value.expression.type === "Identifier" &&
						attribute.value.expression.name === "REPOSITORY_URL",
				)
			) {
				skipUntil = end;
			}
		},
		Literal({ start, value }) {
			if (typeof value === "string") {
				text(start, value);
			}
		},
		TemplateElement({ start, value }) {
			text(start, value.cooked);
		},
		JSXText({ start, value }) {
			text(start, value);
		},
		Identifier: mark,
		JSXIdentifier(node) {
			if (/^[A-Z]/u.test(node.name) && tools.names.has(node.name.toLowerCase())) {
				report(node.start, "tool mark");
			} else {
				mark(node);
			}
		},
		BinaryExpression({ left, operator, right }) {
			if (["===", "!==", "==", "!="].includes(operator)) {
				if (
					[left, right].some((side) => side.type === "Identifier" && side.name === "variant") &&
					[left, right].some((side) => side.type === "Literal" && side.value === "outline")
				) {
					return;
				}
				if (left.type !== "Identifier") {
					branch(left);
				}
				if (right.type !== "Identifier") {
					branch(right);
				}
			}
		},
		SwitchCase({ test }) {
			branch(test);
		},
		Property({ key, value, shorthand }) {
			if (shorthand || (value.type === "Identifier" && value.name === "undefined")) {
				return;
			}
			if (
				value.type === "Literal" &&
				typeof value.value === "string" &&
				value.value.startsWith("/")
			) {
				return;
			}
			// The design system has an outline variant.
			if (key.type === "Identifier" && key.name === "outline") {
				return;
			}
			branch(key);
		},
		CallExpression({ callee, arguments: args }) {
			if (callee.type !== "MemberExpression" || callee.property.type !== "Identifier") {
				return;
			}
			if (callee.property.name === "set" && args[0]?.type === "Literal") {
				branch(args[0]);
			}
			if (callee.property.name === "includes" && callee.object.type === "ArrayExpression") {
				for (const item of callee.object.elements) {
					if (item?.type === "Literal") {
						branch(item);
					}
				}
			}
		},
		NewExpression({ callee, arguments: args }) {
			if (
				callee.type !== "Identifier" ||
				callee.name !== "Map" ||
				args[0]?.type !== "ArrayExpression"
			) {
				return;
			}
			for (const pair of args[0].elements) {
				if (pair?.type === "ArrayExpression" && pair.elements[0]?.type === "Literal") {
					branch(pair.elements[0]);
				}
			}
		},
	}).visit(program);
	return [...errors];
}

/** Every module that a file imports, with type-only imports, re-exports, lazy imports and `import("…").Type`. */
function specifiersOf({ program, module }: ReturnType<typeof parseSync>, source: string): string[] {
	const dynamic: string[] = [];
	function addImport({ source: request }: ESTree.ImportExpression | ESTree.TSImportType) {
		if (request.type === "Literal" && typeof request.value === "string") {
			dynamic.push(request.value);
		}
		if (request.type === "TemplateLiteral" && request.quasis.length === 1) {
			const name = request.quasis[0]?.value.cooked;
			if (name !== undefined && name !== null) {
				dynamic.push(name);
			}
		}
	}
	if (/\bimport\s*[(/]/u.test(source)) {
		new Visitor({ ImportExpression: addImport, TSImportType: addImport }).visit(program);
	}
	return [
		...module.staticImports.map((entry) => entry.moduleRequest.value),
		...module.staticExports.flatMap((statement) =>
			statement.entries.flatMap((entry) => entry.moduleRequest?.value ?? []),
		),
		...dynamic,
	];
}

function resolve(from: string, specifier: string, files: ReadonlySet<string>): string | undefined {
	// Vite's `?raw`, `?url` and `?inline` name the same file.
	const name = specifier.replace(/\?.*$/u, "");
	let base: string;
	if (name.startsWith("/src/")) {
		base = name.slice(5);
	} else if (name.startsWith("@/")) {
		base = name.slice(2);
	} else if (name.startsWith(".")) {
		base = path.posix.join(path.posix.dirname(from), name);
	} else {
		return undefined;
	}
	const stem = base.replace(/\.jsx?$/u, "");
	return [base, `${stem}.ts`, `${stem}.tsx`, `${base}/index.ts`, `${base}/index.tsx`].find(
		(candidate) => files.has(candidate),
	);
}

/** Report each back edge with the complete path, including cycles through three or more features. */
function cycles(graph: ReadonlyMap<string, Set<string>>) {
	const visited = new Set<string>();
	const active = new Map<string, number>();
	const found: string[] = [];
	function visit(folder: string) {
		const start = active.get(folder);
		if (start !== undefined) {
			found.push(
				`Circular dependency: ${[...[...active.keys()].slice(start), folder].join(" -> ")}`,
			);
			return;
		}
		if (visited.has(folder)) {
			return;
		}
		visited.add(folder);
		active.set(folder, active.size);
		for (const next of graph.get(folder) ?? []) {
			visit(next);
		}
		active.delete(folder);
	}
	for (const folder of graph.keys()) {
		visit(folder);
	}
	return found;
}

function routeRequests(from: string, parsed: ReturnType<typeof parseSync>, source: string) {
	if (!moduleRoute.test(from)) return false;
	const requests = specifiersOf(parsed, source).some((name) =>
		/^(?:@\/api\/|@tanstack\/react-query$)/u.test(name),
	);
	if (requests) return true;
	let fetches = false;
	new Visitor({
		CallExpression({ callee }) {
			if (
				(callee.type === "Identifier" && callee.name === "fetch") ||
				(callee.type === "MemberExpression" && !callee.computed && callee.property.name === "fetch")
			) {
				fetches = true;
			}
		},
	}).visit(parsed.program);
	return fetches;
}

function crossesModule(from: string, to: string) {
	const [tree, owner = "", , folder] = from.split("/");
	const [target, other = "", , entry] = to.split("/");
	if (tree === "modules" && (target === "areas" || target === "integrations")) return true;
	if (target !== "modules") return false;
	if (tree === "app" || tree === "routes" || moduleRoute.test(from)) return false;
	if (tree !== "modules" && tree !== "areas") return true;
	if (folder === "shared" && entry !== "shared") return true;
	if (owner === other) return false;
	return entry !== "shared" || !allowedModules.get(owner)?.has(other);
}

function forbidden(
	from: string,
	to: string,
	importer: ReturnType<typeof ownerOf>,
	imported: ReturnType<typeof ownerOf>,
) {
	if (crossesModule(from, to)) return true;
	if (imported.area !== "base" && !/^(?:routes|app)\//u.test(from)) {
		return importer.area !== imported.area;
	}
	if (exampleFile.test(from)) {
		return false;
	}
	return (
		wrongLayer(from, to) ||
		(from.startsWith("components/ui/") && to.startsWith("components/patterns/"))
	);
}

function eagerTargets(
	from: string,
	{ module }: ReturnType<typeof parseSync>,
	files: ReadonlySet<string>,
) {
	const imports = module.staticImports
		.filter(({ entries }) => entries.length === 0 || entries.some((item) => !item.isType))
		.map((entry) => entry.moduleRequest.value);
	const forwards = module.staticExports.flatMap(({ entries }) =>
		entries.flatMap((entry) => (entry.isType ? [] : (entry.moduleRequest?.value ?? []))),
	);
	return new Set([...imports, ...forwards].flatMap((name) => resolve(from, name, files) ?? []));
}

export function measure(root: string) {
	const dir = path.join(root, SOURCE);
	const files = new Set(
		readdirSync(dir, { recursive: true, withFileTypes: true })
			.filter((entry) => entry.isFile())
			.map((entry) =>
				path.relative(dir, path.join(entry.parentPath, entry.name)).split(path.sep).join("/"),
			)
			.filter((file) => TREES.some((tree) => file.startsWith(`${tree}/`))),
	);
	const tools = integrationTools(dir, files);
	const violations: string[] = [];
	const folders = new Map<string, Set<string>>();
	for (const from of [...files].filter((file) => /\.[cm]?tsx?$/u.test(file)).toSorted()) {
		const importer = ownerOf(from);
		const misplaced = placement(from);
		if (misplaced !== null) {
			violations.push(misplaced);
		}
		const shared = toolOf(from, tools) === undefined && sharedPresentation(from);
		const source = readFileSync(path.join(dir, from), "utf8");
		const parsed = parseSync(from, source);
		if (parsed.errors.length > 0) {
			throw new Error(`${from}: ${parsed.errors[0]?.message ?? "cannot be parsed"}`);
		}
		if (routeRequests(from, parsed, source)) violations.push(`${from} makes a request`);
		if (shared) {
			violations.push(...checkPresentation(from, source, parsed.program, tools));
		}
		violations.push(...globViolations(from, parsed.program, source));
		const eager = eagerTargets(from, parsed, files);
		const targets = new Set(
			specifiersOf(parsed, source).flatMap((specifier) => resolve(from, specifier, files) ?? []),
		);
		for (const to of targets) {
			if (eager.has(to) && eagerView(from, to)) {
				violations.push(`${from} eagerly imports ${to}`);
			}
			const imported = ownerOf(to);
			if (
				breaksIntegrationBoundary(from, to, tools, shared) ||
				forbidden(from, to, importer, imported)
			) {
				violations.push(`${from} imports ${to}`);
			} else if (
				importer.folder !== undefined &&
				imported.folder !== undefined &&
				importer.folder !== imported.folder &&
				!exampleFile.test(from)
			) {
				const links = folders.get(importer.folder) ?? new Set<string>();
				links.add(imported.folder);
				folders.set(importer.folder, links);
			}
		}
	}
	return [...violations, ...cycles(folders)];
}

if (import.meta.main) {
	const actual = measure(path.resolve(import.meta.dirname, ".."));
	const baseline = readFileSync(path.join(architecture, "webapp-structure.txt"), "utf8")
		.split(/\r?\n/u)
		.flatMap((line) => storeEntry(line)?.key ?? []);
	const errors = ratchetProblems(actual, baseline, undefined);
	if (errors.length > 0) {
		console.error(errors.join("\n"));
		console.error(
			"Compose areas in routes. Remove cycles between features. Keep tool names, marks and presentation rules in the tool’s integration folder.",
		);
		process.exitCode = 1;
	}
}
