/** Routes and integration fixtures compose areas. Shared code cannot import a product area. */
import { readFileSync } from "node:fs";
import path from "node:path";
import { type ESTree, parseSync, Visitor } from "vite-plus";
// oxlint-disable-next-line import/no-relative-parent-imports -- The web app owns the names of its areas and pattern groups.
import { patternGroups, productAreas } from "../webapp/src/stories/story-groups.ts";
import { BASELINE_DIRECTORY, storeEntry } from "./lib/architecture-baselines.ts";
import { moduleGraph } from "./lib/module-graph.ts";

import {
	webSource as SOURCE,
	sourceFiles,
	operationOwners,
	operationIds,
	resolveImport,
	requests,
} from "./lib/web-imports.ts";

const architecture = path.resolve(import.meta.dirname, "..", BASELINE_DIRECTORY);
const moduleEdges = moduleGraph(
	readFileSync(path.resolve(import.meta.dirname, "../architecture/modules.tsv"), "utf8"),
);
const areas = new Set(productAreas.map(({ id }) => id));
const webOwners = new Set(
	[...moduleEdges.keys()]
		.filter((name) => name.startsWith("areas/"))
		.map((name) => name.split("/")[1]),
);
if (areas.size !== webOwners.size || [...areas].some((area) => !webOwners.has(area))) {
	throw new Error("The Storybook areas and architecture/modules.tsv must agree.");
}

export function upwardImport(owner: string, other: string) {
	return owner !== other && moduleEdges.get(owner)?.has(other) !== true;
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
const trees = new Set([
	...level.keys(),
	"environment",
	"mocks",
	"stories",
	"test",
	"types",
	"assets",
	"styles",
]);
const rootFiles = new Set(["main.tsx", "api.ts", "routeTree.gen.ts"]);
const examples =
	/^(?:stories|mocks|test)\/|\/(?:__mocks__|testing)\/|\.(?:test|stories|spec)\.[cm]?[jt]sx?$|(?:^|[/-])(?:fixtures?|examples)\.tsx?$|^app\/[^/]+-example\.tsx?$|^routes\/.*\/-[^/]+-server\.ts$/u;
const publicFile = /^modules\/[^/]+\/[^/]+\/shared\//u;

const byKind = new Set([
	"common",
	"util",
	"utils",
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

function modulePlacement(file: string) {
	const [, owner = "", part = "", ...rest] = file.split("/");
	if (part === "routes.ts" && rest.length === 0 && moduleEdges.has(owner)) {
		return null;
	}
	if (rest.length === 0 || !moduleEdges.has(`${owner}/${part}`)) {
		return `${file} has no module part`;
	}
	if (rest.slice(0, -1).some((name) => byKind.has(name))) {
		return `${file} groups files by kind`;
	}
	return null;
}
function placement(file: string) {
	const [tree, owner = "", part = "", child] = file.split("/");
	if (!file.startsWith("../") && !trees.has(tree ?? "") && !rootFiles.has(file)) {
		return `${file} has no source root`;
	}
	if (tree === "modules") {
		return modulePlacement(file);
	}
	if (tree === "areas" && (child === undefined || !moduleEdges.has(`areas/${owner}/${part}`))) {
		return `${file} has no area part`;
	}
	if (tree === "domain" && (!moduleEdges.has(`domain/${owner}`) || !part)) {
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
	["tool-navigation", "membership"],
]);

function isGlob(callee: ESTree.Node) {
	if (callee.type !== "MemberExpression" || callee.object.type !== "MetaProperty") {
		return false;
	}
	const { property } = callee;
	return (
		(property.type === "Identifier" && property.name === "glob") ||
		(property.type === "Literal" && property.value === "glob")
	);
}

function toolLookups(
	from: string,
	program: ESTree.Program,
	source: string,
	files: ReadonlySet<string>,
) {
	const targets = new Set<string>();
	const errors: string[] = [];
	if (!source.includes("glob")) {
		return { errors, targets };
	}
	new Visitor({
		CallExpression({ callee, arguments: args }) {
			if (!isGlob(callee)) {
				return;
			}
			const [request, options] = args;
			const glob = request?.type === "Literal" ? request.value : undefined;
			if (
				from === "stories/practice-guidance-story-mock-data.ts" &&
				(glob === "@bundled-practices/**/*.{md,svg}" ||
					glob === "@bundled-practices/review-ready-work/scope-one-reviewable-change/**/*.{md,svg}")
			) {
				return;
			}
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
				return;
			}
			const pattern = path.posix.join(path.posix.dirname(from), glob);
			for (const candidate of files) {
				if (path.posix.matchesGlob(candidate, pattern)) {
					targets.add(candidate);
				}
			}
		},
	}).visit(program);
	return { errors, targets };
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
	if (tree === "modules") {
		return area !== "context" || folders[0] !== "integrations";
	}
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
				!["Map", "Set"].includes(callee.name) ||
				args[0]?.type !== "ArrayExpression"
			) {
				return;
			}
			for (const pair of args[0].elements) {
				if (callee.name === "Set") {
					branch(pair);
				} else if (pair?.type === "ArrayExpression" && pair.elements[0]?.type === "Literal") {
					branch(pair.elements[0]);
				}
			}
		},
	}).visit(program);
	return [...errors];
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

function routeRequests(from: string, parsed: ReturnType<typeof parseSync>, names: string[]) {
	if (!moduleRoute.test(from)) {
		return false;
	}
	const sends = names.some((name) => /^(?:@\/api\/|@tanstack\/react-query$)/u.test(name));
	if (sends) {
		return true;
	}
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

function crossesModule(from: string, to: string, routes: ReadonlySet<string>) {
	const [tree, owner = "", part = "", folder] = from.split("/");
	const [target, other = "", destination = "", entry] = to.split("/");
	if (tree === "modules" && (target === "areas" || target === "integrations")) {
		return true;
	}
	if (target !== "modules") {
		return false;
	}
	if (/^(?:app\/|routes\/|routeTree\.gen\.ts$)/u.test(from) || routes.has(from)) {
		return false;
	}
	// A test of the whole app takes the example data that a part keeps beside its screens.
	if (/^(?:stories|test|mocks)\//u.test(from) && examples.test(to)) {
		return false;
	}
	if (tree !== "modules" && tree !== "areas") {
		return true;
	}
	return forbiddenPart(owner, part, folder, other, destination, entry);
}

function forbiddenPart(
	owner: string,
	part: string,
	folder: string | undefined,
	other: string,
	destination: string,
	entry: string | undefined,
) {
	if (folder === "shared" && entry !== "shared") {
		return true;
	}
	if (owner !== other) {
		return entry !== "shared" || upwardImport(owner, other);
	}
	if (part === destination) {
		if (part === "integrations" && folder !== entry) {
			return true;
		}
		return false;
	}
	return upwardImport(`${owner}/${part}`, `${other}/${destination}`);
}

function forbidden(
	from: string,
	to: string,
	importer: ReturnType<typeof ownerOf>,
	imported: ReturnType<typeof ownerOf>,
) {
	if (from.startsWith("modules/") && !examples.test(from) && examples.test(to)) {
		return true;
	}
	if (from.startsWith("../")) {
		return to.startsWith("areas/") || to.startsWith("modules/");
	}
	if (from.startsWith("modules/") && to.startsWith("modules/")) {
		return false;
	}
	if (imported.area !== "base" && !/^(?:routes|app|stories|test|mocks)\//u.test(from)) {
		return importer.area !== imported.area;
	}
	if (
		/\.(?:test|stories|spec)\.tsx?$/u.test(from) ||
		/^(?:stories|test|mocks)\//u.test(from) ||
		from === "main.tsx" ||
		from === "routeTree.gen.ts"
	) {
		return false;
	}
	return (
		wrongLayer(from, to) ||
		(from.startsWith("components/ui/") && to.startsWith("components/patterns/"))
	);
}

function registeredRoutes(dir: string, files: ReadonlySet<string>) {
	const imports = new Set<string>();
	const app = "app/routes.ts";
	if (files.has(app)) {
		const parsed = parseSync(app, readFileSync(path.join(dir, app), "utf8"));
		for (const entry of parsed.module.staticImports) {
			const target = resolveImport(app, entry.moduleRequest.value, files);
			if (target != null) {
				imports.add(target);
			}
		}
	}
	const routes = new Set<string>();
	for (const file of imports) {
		if (!/^modules\/[^/]+\/routes\.ts$/u.test(file)) {
			continue;
		}
		const { program } = parseSync(file, readFileSync(path.join(dir, file), "utf8"));
		new Visitor({
			Property({ key, value }) {
				if (
					key.type === "Identifier" &&
					key.name === "file" &&
					value.type === "Literal" &&
					typeof value.value === "string" &&
					value.value.startsWith(`${path.posix.dirname(file)}/`) &&
					moduleRoute.test(value.value)
				) {
					routes.add(value.value);
				}
			},
		}).visit(program);
	}
	return routes;
}

function outsideConsumer(from: string, to: string) {
	return (
		publicFile.test(to) &&
		!examples.test(from) &&
		from.split("/").slice(0, 3).join("/") !== to.split("/").slice(0, 3).join("/")
	);
}
function publicExports(from: string, parsed: ReturnType<typeof parseSync>, violations: string[]) {
	const published = new Set<string>();
	if (publicFile.test(from) && !examples.test(from)) {
		for (const statement of parsed.module.staticExports) {
			for (const entry of statement.entries) {
				if (entry.moduleRequest) {
					violations.push(`${from} re-exports another file`);
				} else {
					published.add(`${from}#${entry.exportName.name ?? "default"}`);
				}
			}
		}
	}
	return published;
}

export function project(root: string) {
	const dir = path.join(root, SOURCE);
	const files = sourceFiles(root);
	const tools = integrationTools(dir, files);
	const routes = registeredRoutes(dir, files);
	const operations = operationOwners(root);
	const folders = new Set(
		[...files].flatMap((file) => [2, 3].map((depth) => file.split("/").slice(0, depth).join("/"))),
	);
	// A module owns all its operations. While old files are left in its area, only the parts that have moved own theirs.
	const migrated = (part: string) => {
		const [module = "", folder] = part.split("/");
		return folders.has(`areas/${module}`)
			? folder !== undefined && folders.has(`modules/${part}`)
			: folders.has(`modules/${module}`);
	};
	function wrongOperation(from: string, to: string, names: ReadonlySet<string>) {
		const ids = operationIds(to, names);
		if (!ids || from.startsWith("api/")) {
			return false;
		}
		const [tree, owner = "", part = ""] = from.split("/");
		const owners = ids.map((id) => operations.get(id));
		if (tree !== "modules") {
			return owners.some((caller) => caller !== undefined && migrated(caller));
		}
		return (
			publicFile.test(from) ||
			ids.length === 0 ||
			owners.some((caller) => caller !== `${owner}/${part}`)
		);
	}
	function checkSource(from: string, source: string, violations: string[]) {
		const misplaced = placement(from);
		if (misplaced !== null) {
			violations.push(misplaced);
		}
		const shared = toolOf(from, tools) === undefined && sharedPresentation(from);
		const parsed = parseSync(from, source);
		if (parsed.errors.length > 0) {
			throw new Error(`${from}: ${parsed.errors[0]?.message ?? "cannot be parsed"}`);
		}
		const { result, computed } = requests(parsed, source);
		if (computed) {
			violations.push(`${from} has a computed import`);
		}
		if (routeRequests(from, parsed, [...result.keys()])) {
			violations.push(`${from} makes a request`);
		}
		if (shared) {
			violations.push(...checkPresentation(from, source, parsed.program, tools));
		}
		const { errors, targets } = toolLookups(from, parsed.program, source, files);
		violations.push(...errors);
		return { result, shared, parsed, targets };
	}
	function inspect(from: string, source: string) {
		const violations: string[] = [];
		const importer = ownerOf(from);
		const { result, shared, parsed, targets } = checkSource(from, source, violations);
		const consumed = new Set<string>();
		const published = publicExports(from, parsed, violations);
		for (const [request, { eager, names }] of result) {
			const to = resolveImport(from, request, files);
			if (to === undefined) {
				continue;
			}
			if (to === null) {
				violations.push(`${from} cannot resolve ${request}`);
				continue;
			}
			if (eager && eagerView(from, to)) {
				violations.push(`${from} eagerly imports ${to}`);
			}
			const imported = ownerOf(to);
			if (moduleRoute.test(from) && to.startsWith("api/")) {
				violations.push(`${from} makes a request`);
			} else if (
				wrongOperation(from, to, names) ||
				crossesModule(from, to, routes) ||
				breaksIntegrationBoundary(from, to, tools, shared) ||
				forbidden(from, to, importer, imported)
			) {
				violations.push(`${from} imports ${to}`);
				continue;
			}
			targets.add(to);
			if (outsideConsumer(from, to)) {
				for (const name of names) {
					consumed.add(`${to}#${name}`);
				}
			}
		}
		return { violations, targets, consumed, published, importer };
	}
	return { files, dir, inspect };
}

export function measure(root: string) {
	const { dir, files, inspect } = project(root);
	const violations: string[] = [];
	const folders = new Map<string, Set<string>>();
	const dependencies = new Map<string, Set<string>>();
	const published = new Set<string>();
	const consumed = new Set<string>();
	for (const from of [...files].filter((file) => /\.[cm]?[jt]sx?$/u.test(file)).toSorted()) {
		const report = inspect(from, readFileSync(path.join(dir, from), "utf8"));
		violations.push(...report.violations);
		for (const name of report.consumed) {
			consumed.add(name);
		}
		for (const name of report.published) {
			published.add(name);
		}
		dependencies.set(from, report.targets);
		if (examples.test(from)) {
			continue;
		}
		const { folder } = report.importer;
		const edges = new Set<string>();
		for (const to of report.targets) {
			const other = ownerOf(to).folder;
			if (folder !== undefined && other !== undefined && folder !== other) {
				edges.add(other);
			}
			if (from.startsWith("modules/") && to.startsWith("modules/")) {
				edges.add(to);
			}
		}
		const key = folder ?? from;
		folders.set(key, new Set([...(folders.get(key) ?? []), ...edges]));
	}
	// Some tools keep production views beside their Storybook examples. Follow actual imports from each entry.
	const production = new Set(
		[...dependencies.keys()].filter(
			(file) =>
				!examples.test(file) &&
				/^(?:main\.tsx|modules\/|integrations\/[^/]+\/[^/]+\.ts$|\.\.\/\.\.\/extension\/src\/entrypoints\/)/u.test(
					file,
				),
		),
	);
	for (const file of production) {
		for (const target of dependencies.get(file) ?? []) {
			if (examples.test(target)) {
				violations.push(`${file} imports ${target}`);
			} else {
				production.add(target);
			}
		}
	}
	for (const name of published) {
		if (!consumed.has(name)) {
			violations.push(`${name} has no outside consumer`);
		}
	}
	return [...new Set([...violations, ...cycles(folders)])];
}

export const baseline = readFileSync(path.join(architecture, "webapp-structure.txt"), "utf8")
	.split(/\r?\n/u)
	.flatMap((line) => storeEntry(line)?.key ?? []);
