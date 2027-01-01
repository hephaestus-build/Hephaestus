/** Routes and integration fixtures compose areas. Shared code cannot import a product area. */
import { readdirSync, readFileSync } from "node:fs";
import path from "node:path";
import { type ESTree, parseSync, Visitor } from "vite-plus";
// oxlint-disable-next-line import/no-relative-parent-imports -- The web app owns the names of its areas and pattern groups.
import { patternGroups, productAreas } from "../webapp/src/stories/story-groups.ts";

const SOURCE = "webapp/src";
const TREES = ["areas", "components", "hooks", "integrations", "lib", "routes", "runtime"];

// Match the same declaration glob as integrations/tools.ts. The directory, display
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

/** Context holds three areas, each one folder down. Every other area is one folder. */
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
		if (area === "site") {
			return feature === "landing";
		}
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
		return (
			area === "context/queries" ||
			area === "mentoring" ||
			area === "profile" ||
			area === "reviews" ||
			area === "evaluation" ||
			area === "learning"
		);
	}
	if (tree === "routes") {
		return !/^routes\/(?:-settings\/|[^/]+\.installations\.|_authenticated\/(?:admin\.(?!(?:catalog|practice|reviews|usage|work))|workspaces\/new\/|w\/[^/]+\/admin\/integrations\/))/u.test(
			file,
		);
	}
	return (
		tree === "integrations" ||
		tree === "lib" ||
		(tree === "components" && !file.startsWith("components/patterns/navigation/shell/"))
	);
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
const layers = new Set([
	"brand",
	"design-system",
	"figma",
	"icons",
	"patterns",
	"practice-vocabulary",
	"ui",
]);
const areas = new Set(productAreas.map(({ id }) => id));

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

/** Use the directory as the owner. Each admin feature has its own folder under admin. */
function owner(file: string) {
	const [tree, area, ...rest] = parts(file);
	if (tree === "components") {
		checkLayer(file);
	}
	if (tree !== "areas") {
		return { area: "base" };
	}
	if (area === undefined || !areas.has(area.split("/")[0] ?? "") || rest.length === 0) {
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
			if (
				file.startsWith("lib/commands/") &&
				key.type === "Literal" &&
				key.value === "product-feedback"
			) {
				skipUntil = value.end;
			}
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
	if (name.startsWith("@/")) {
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
		const importer = owner(from);
		const shared = toolOf(from, tools) === undefined && sharedPresentation(from);
		const source = readFileSync(path.join(dir, from), "utf8");
		const parsed = parseSync(from, source);
		if (parsed.errors.length > 0) {
			throw new Error(`${from}: ${parsed.errors[0]?.message ?? "cannot be parsed"}`);
		}
		if (shared) {
			violations.push(...checkPresentation(from, source, parsed.program, tools));
		}
		const targets = new Set(
			specifiersOf(parsed, source).flatMap((specifier) => resolve(from, specifier, files) ?? []),
		);
		for (const to of targets) {
			if (breaksIntegrationBoundary(from, to, tools, shared)) {
				violations.push(`${from} imports ${to}`);
				continue;
			}
			if (from.startsWith("routes/")) {
				continue;
			}
			const imported = owner(to);
			if (imported.area === "base") {
				if (
					from.startsWith("components/ui/") &&
					/^components\/(?:patterns|practice-vocabulary)\//u.test(to) &&
					!/\.(?:test|stories)\.tsx?$/u.test(from)
				) {
					violations.push(`${from} imports ${to}`);
				}
				continue;
			}
			if (importer.area !== imported.area) {
				violations.push(`${from} imports ${to}`);
			} else if (
				importer.folder !== undefined &&
				imported.folder !== undefined &&
				importer.folder !== imported.folder &&
				!/\.(?:test|stories)\.tsx?$/u.test(from)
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
	const errors = measure(path.resolve(import.meta.dirname, ".."));
	if (errors.length > 0) {
		console.error(errors.join("\n"));
		console.error(
			"Compose areas in routes. Remove cycles between features. Keep tool names, marks and presentation rules in the tool’s integration folder.",
		);
		process.exitCode = 1;
	}
}
