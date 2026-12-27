/**
 * Fails when a change takes from an operator or a script author what the latest stable release
 * promised, unless it heads for a major release. Below 1.0.0 it reads nothing and refuses nothing,
 * so the 1.0 cutovers land freely. docs/contributor/ci-cd.mdx § Public contract gate owns the rules
 * and docs/admin/compatibility-policy.mdx owns the promise.
 *
 * Usage: vp run gate:public-contract [--base vX.Y.Z[-rc.N]]
 */
import { existsSync } from "node:fs";
import { readdir, readFile } from "node:fs/promises";
import path from "node:path";
import { parseArgs } from "node:util";
import { practiceIndex, practiceText } from "./lib/practice-folders.ts";

import { parse } from "yaml";

import {
	fileAt,
	headsForMajorRelease,
	latestStableTag,
	majorOf,
} from "./check-api-compatibility.ts";
import { asArray, asRecord, asString, parseJson } from "./lib/json.ts";
import { output } from "./lib/process.ts";
import { narrowedChartValues, removedChartValues } from "./verify-changesets.ts";

const ROOT = path.resolve(import.meta.dirname, "..");

const CHART_SCHEMA = "deploy/chart/hephaestus/values.schema.json";
const ALERT_RULES = "deploy/chart/hephaestus/files/hephaestus-alerts.yml";
const API_SPEC = "server/openapi.yaml";
const CATALOG = "server/application/src/main/resources/practices/catalog.yaml";
const SCRIPT_CONTRACT = "docker/agents/practice-scripts/lib/core/contract.ts";
const ROUTE_TREE = "webapp/src/routeTree.gen.ts";
const PROBLEM_TYPES =
	"server/application/src/main/java/de/tum/cit/aet/hephaestus/platform/errors/ProblemType.java";
/** The chart templates: each key of the release Secret that they read. */
const CHART_TEMPLATES = "deploy/chart/hephaestus/templates/";

/**
 * The files that the `exports` map of `docker/agents/practice-scripts/package.json` names: what a
 * practice script can import. A script cannot import any other module.
 */
const SCRIPT_ENTRY_POINTS = [
	"docker/agents/practice-scripts/lib/api.ts",
	"docker/agents/practice-scripts/kits/scm/api.ts",
	"docker/agents/practice-scripts/kits/chat/index.ts",
	"docker/agents/practice-scripts/kits/docs/index.ts",
];

/** The script contract's values that a change may not widen or narrow in a minor release. */
const CLOSED_CONSTANTS = ["CONTRACT_VERSION", "OUTCOMES", "SEVERITIES"];

/** Routes that the links Hephaestus posted in provider comments, Slack and email point to. */
export const DEEP_LINKS = [
	"/w/$workspaceSlug/feedback/$itemId",
	"/w/$workspaceSlug/conversation",
	"/settings",
	"/unsubscribe",
];

const CONTRACT_FILES = [
	CHART_SCHEMA,
	ALERT_RULES,
	API_SPEC,
	CATALOG,
	SCRIPT_CONTRACT,
	PROBLEM_TYPES,
	...SCRIPT_ENTRY_POINTS,
];

/** Identifiers in PromQL that are not metrics. */
const PROMQL_WORDS = new Set([
	"and",
	"or",
	"unless",
	"bool",
	"offset",
	"inf",
	"nan",
	"group_left",
	"group_right",
]);

/** The metrics that a PromQL expression reads: its names, without comments, labels, strings and functions. */
export function metricsIn(expression: string): string[] {
	const bare = expression
		.replaceAll(/#.*$/gmu, "")
		.replaceAll(/"[^"]*"/gu, "")
		.replaceAll(/\{[^}]*\}/gu, "")
		.replaceAll(/\[[^\]]*\]/gu, "")
		.replaceAll(/\b(?:by|without|on|ignoring|group_left|group_right)\s*\([^)]*\)/gu, "");
	return [...bare.matchAll(/(?<![\w:.])[a-zA-Z_:][\w:]*(?![\w:]*\s*\()/gu)]
		.map(([name]) => name)
		.filter((name) => !PROMQL_WORDS.has(name.toLowerCase()));
}

/** Each alert name of a rules file as `alert X`, and each metric its rules read as `metric Y`. */
export function alertNames(rules: string): Set<string> {
	const names = new Set<string>();
	for (const group of asArray(asRecord(parse(rules), ALERT_RULES).groups, "groups")) {
		for (const rule of asArray(asRecord(group, "group").rules, "rules")) {
			const { alert, expr } = asRecord(rule, "rule");
			if (typeof alert === "string") {
				names.add(`alert ${alert}`);
			}
			for (const metric of metricsIn(asString(expr, "rule expr"))) {
				names.add(`metric ${metric}`);
			}
		}
	}
	return names;
}

/** The practice definition of the API, with the schemas that it names. */
const definitionSchema = (spec: string) => ({
	$ref: "#/$defs/PracticeDefinition",
	$defs: asRecord(asRecord(parse(spec), API_SPEC).components, "components").schemas,
});

/** Each group and practice slug of the bundled catalog. */
export function catalogSlugs(catalog: string): Set<string> {
	const slugs = new Set<string>();
	for (const group of asArray(asRecord(parse(catalog), CATALOG).groups, "groups")) {
		const { slug, practices } = asRecord(group, "group");
		slugs.add(`group ${asString(slug, "group slug")}`);
		for (const practice of asArray(practices, "practices")) {
			slugs.add(`practice ${asString(asRecord(practice, "practice").slug, "practice slug")}`);
		}
	}
	return slugs;
}

/** The domain-qualified key of a catalog identity. */
function identityKey(identity: unknown): string {
	const { domain, key } = asRecord(identity, "identity");
	return `${asString(domain, "identity domain")}/${asString(key, "identity key")}`;
}

/** What the catalog says about one identity key: the item kind it judges, and whether it is retired. */
export interface CatalogIdentity {
	kind: string;
	retired: boolean;
	/** The key of the identity that holds this key: itself, or the practice that lists it in `formerly`. */
	owner: string;
	/** The comparability classes of that identity: each a list of review digests, named by the first. */
	classes: string[][];
	/** The slug of the practice that holds the identity; a retired identity has none. */
	slug?: string;
}

/**
 * Each identity key of the bundled catalog (ADR 0130), with its item kind: the key of each practice, of each retired
 * practice, and each former key, which still names the same practice.
 */
export function catalogIdentities(catalog: string): Map<string, CatalogIdentity> {
	const identities = new Map<string, CatalogIdentity>();
	const add = (identity: unknown, kind: unknown, slug: string | undefined) => {
		const owner = identityKey(identity);
		const { classes } = asRecord(identity, "identity");
		const entry = {
			kind: asString(kind, "practice kind"),
			retired: slug === undefined,
			owner,
			...(slug === undefined ? {} : { slug }),
			classes: (classes === undefined ? [] : asArray(classes, "classes")).map((digests) =>
				asArray(digests, "class").map((digest) => asString(digest, "digest")),
			),
		};
		identities.set(owner, entry);
		const { formerly } = asRecord(identity, "identity");
		for (const former of formerly === undefined ? [] : asArray(formerly, "formerly")) {
			identities.set(asString(former, "former key"), entry);
		}
	};
	const root = asRecord(parse(catalog), CATALOG);
	for (const group of asArray(root.groups, "groups")) {
		for (const entry of asArray(asRecord(group, "group").practices, "practices")) {
			const practice = asRecord(entry, "practice");
			if (practice.identity !== undefined) {
				add(practice.identity, practice.kind, asString(practice.slug, "practice slug"));
			}
		}
	}
	const retired =
		root.retiredIdentities === undefined
			? []
			: asArray(root.retiredIdentities, "retiredIdentities");
	for (const entry of retired) {
		const practice = asRecord(entry, "retired practice");
		add(practice.identity, practice.kind, undefined);
	}
	return identities;
}

/**
 * A released identity is never lost, never moves to another item kind, never comes back once retired, and its keys
 * stay together: the keys that one identity holds move to one successor, and two identities never merge into one.
 * Stored versions and growth hold the key, so a lost key strands them, and a key on another kind or under another
 * practice would compare judgements of different work. Each rule holds across every release, so no major release
 * waives it.
 */
export function identityBreaks(
	base: Map<string, CatalogIdentity>,
	head: Map<string, CatalogIdentity>,
): string[] {
	return [
		...keyBreaks(base, head),
		...ownerBreaks(base, head),
		...slugBreaks(base, head),
		...classBreaks(base, head),
	];
}

/** Each practice of the catalog by slug, with the identity that it holds. */
function practicesBySlug(identities: Map<string, CatalogIdentity>): Map<string, CatalogIdentity> {
	return new Map(
		[...identities].flatMap(([key, entry]) =>
			entry.slug !== undefined && key === entry.owner ? [[entry.slug, entry] as const] : [],
		),
	);
}

/**
 * A practice that stays in the catalog keeps its identity: its new identity is the released one, or lists the
 * released key in `formerly`. Otherwise a new adoption of the practice gets another key than an earlier adoption.
 * A practice that changes its item kind is a new practice and takes a new key, and `keyBreaks` reports a lost key.
 */
function slugBreaks(
	base: Map<string, CatalogIdentity>,
	head: Map<string, CatalogIdentity>,
): string[] {
	const now = practicesBySlug(head);
	const breaks: string[] = [];
	for (const [slug, released] of practicesBySlug(base)) {
		const current = now.get(slug);
		const holder = head.get(released.owner);
		if (
			current !== undefined &&
			current.kind === released.kind &&
			holder !== undefined &&
			holder.owner !== current.owner
		) {
			breaks.push(
				`The catalog gave the practice ${slug} the identity ${current.owner} instead of ${released.owner}; a practice keeps its identity`,
			);
		}
	}
	return breaks;
}

/** Each released key stays, keeps its item kind and does not come back once retired. */
function keyBreaks(
	base: Map<string, CatalogIdentity>,
	head: Map<string, CatalogIdentity>,
): string[] {
	const practices = practicesBySlug(head);
	const breaks: string[] = [];
	for (const [key, before] of base) {
		const after = head.get(key);
		const stays = before.slug === undefined ? undefined : practices.get(before.slug);
		if (after === undefined && stays?.kind === before.kind) {
			breaks.push(
				`The catalog lost the identity ${key}; list it in formerly of the practice ${String(stays.slug)}`,
			);
		} else if (after === undefined) {
			breaks.push(`The catalog lost the identity ${key}; retire it in retiredIdentities instead`);
		} else if (after.kind !== before.kind) {
			breaks.push(
				`The catalog moved the identity ${key} from ${before.kind} to ${after.kind}; give the new kind its own key`,
			);
		} else if (before.retired && !after.retired) {
			breaks.push(
				`The catalog brought back the retired identity ${key}; give the practice a new key`,
			);
		}
	}
	return breaks;
}

/** The keys of one released identity move to one successor, and two released identities never share one. */
function ownerBreaks(
	base: Map<string, CatalogIdentity>,
	head: Map<string, CatalogIdentity>,
): string[] {
	const successors = new Map<string, Set<string>>();
	for (const [key, before] of base) {
		const after = head.get(key);
		if (after !== undefined) {
			successors.set(before.owner, (successors.get(before.owner) ?? new Set()).add(after.owner));
		}
	}
	const breaks: string[] = [];
	const predecessors = new Map<string, string[]>();
	for (const [owner, next] of successors) {
		if (next.size > 1) {
			breaks.push(
				`The catalog split the keys of the identity ${owner} over ${[...next].join(", ")}; keep them on one practice`,
			);
		}
		for (const successor of next) {
			predecessors.set(successor, [...(predecessors.get(successor) ?? []), owner]);
		}
	}
	for (const [successor, owners] of predecessors) {
		if (owners.length > 1) {
			breaks.push(
				`The catalog merged the identities ${owners.join(", ")} into ${successor}; each keeps its own practice`,
			);
		}
	}
	return breaks;
}

/** A stored class never changes, so a released class keeps its first digest first and keeps each of its digests. */
function classBreaks(
	base: Map<string, CatalogIdentity>,
	head: Map<string, CatalogIdentity>,
): string[] {
	const breaks: string[] = [];
	for (const [key, before] of base) {
		const after = head.get(key);
		if (key !== before.owner || after === undefined) {
			continue;
		}
		for (const released of before.classes) {
			const [first = ""] = released;
			const kept = after.classes.find(([leader]) => leader === first);
			if (kept === undefined || !released.every((digest) => kept.includes(digest))) {
				breaks.push(
					`The catalog changed the released class ${first} of ${key}; keep its first digest first and keep its digests`,
				);
			}
		}
	}
	return breaks;
}

/** Each problem type slug that a client can branch on: the enum constants, lowercase and hyphenated. */
export function problemSlugs(source: string): Set<string> {
	const body = /\benum\s+ProblemType\s*\{(?<body>[^;]*)/u.exec(source)?.groups?.body ?? "";
	return new Set(
		body
			.replaceAll(/\/\*[\s\S]*?\*\/|\/\/.*$/gmu, "")
			.split(",")
			.map((constant) => constant.trim())
			.filter((constant) => /^[A-Z][A-Z0-9_]*$/u.test(constant))
			.map((constant) => constant.toLowerCase().replaceAll("_", "-")),
	);
}

/**
 * Each key of the release Secret that the chart templates read: a `hephaestus.secretEnv` call names
 * it with `key`, or else with `env`, and a `secretKeyRef` names it with `key`. A key is required when
 * one read does not mark it optional.
 */
export function secretKeys(templates: string): Map<string, boolean> {
	const keys = new Map<string, boolean>();
	const read = (key: string, optional: boolean) =>
		keys.set(key, (keys.get(key) ?? false) || !optional);
	for (const { groups } of templates.matchAll(
		/"hephaestus\.secretEnv"\s*\(dict(?<arguments>[^)]*)\)/gu,
	)) {
		const argument = (name: string) =>
			new RegExp(`"${name}"\\s+("(?<text>[^"]*)"|(?<bare>\\w+))`, "u").exec(groups?.arguments ?? "")
				?.groups;
		const key = argument("key")?.text ?? argument("env")?.text;
		if (key === undefined) {
			throw new Error(`A secretEnv call names no literal key: ${groups?.arguments ?? ""}`);
		}
		read(key, argument("optional")?.bare === "true");
	}
	for (const { groups } of templates.matchAll(
		/secretKeyRef:\s*\n(?<body>(?:[ \t]+\S[^\n]*\n?)+)/gu,
	)) {
		const key = /^\s*key:\s*(?<key>[A-Z][A-Z0-9_]*)\s*$/mu.exec(groups?.body ?? "")?.groups?.key;
		if (key !== undefined) {
			read(key, /^\s*optional:\s*true\s*$/mu.test(groups?.body ?? ""));
		}
	}
	return keys;
}

/** The text of every chart template in `files`. */
const templatesIn = (files: ReadonlyMap<string, string>) =>
	[...files]
		.filter(([file]) => file.startsWith(CHART_TEMPLATES))
		.map(([, text]) => text)
		.join("\n");

/** Each Secret key that `head` requires and `base` did not: a new key, or an optional one made required. */
const newlyRequiredSecretKeys = (base: string, head: string) => {
	const before = secretKeys(base);
	return [...secretKeys(head)]
		.filter(([key, required]) => required && before.get(key) !== true)
		.map(([key]) => key)
		.toSorted();
};

/** The names of one `export { … }` list, each under the name that it exports. */
const namesInList = (list: string) =>
	list
		.replaceAll(/\/\*[\s\S]*?\*\/|\/\/.*$/gmu, "")
		.split(",")
		.map(
			(entry) =>
				entry
					.trim()
					.split(/\s+as\s+/u)
					.at(-1)
					?.replace(/^type\s+/u, "") ?? "",
		)
		.filter((name) => name !== "");

/** What a TypeScript module exports: its declarations, its lists, its default and each `export *`. */
export function exportedNames(source: string): Set<string> {
	const declared = source.matchAll(
		/^export\s+(?:declare\s+)?(?:abstract\s+)?(?:async\s+)?(?:function\*?|const\s+enum|const|let|class|interface|type|enum|namespace)\s+(?<name>[A-Za-z_$][\w$]*)/gmu,
	);
	const listed = source.matchAll(/^export\s+(?:type\s+)?\{(?<list>[^}]*)\}/gmu);
	const whole = source.matchAll(/^export\s+\*(?:\s+as\s+[\w$]+)?\s+from\s+["'][^"']+["']/gmu);
	return new Set([
		...[...declared].flatMap(({ groups }) => groups?.name ?? []),
		...[...listed].flatMap(({ groups }) => namesInList(groups?.list ?? "")),
		...[...whole].map(([statement]) => statement.replaceAll(/\s+/gu, " ")),
		...(/^export\s+default\b/mu.test(source) ? ["default"] : []),
	]);
}

/** The text of `export const name = … as const`, without its spacing. Undefined when it is not there. */
export function closedConstant(source: string, name: string): string | undefined {
	return new RegExp(`^export const ${name} = (?<value>[\\s\\S]*?) as const;`, "mu")
		.exec(source)
		?.groups?.value?.replaceAll(/\s+/gu, "");
}

const contentOf = (files: ReadonlyMap<string, string>, file: string) => {
	const text = files.get(file);
	if (text === undefined) {
		throw new Error(
			`${file} is missing. Update the file list in scripts/check-public-contract.ts.`,
		);
	}
	return text;
};

async function identitiesAt(read: (file: string) => Promise<string>) {
	const index = practiceIndex(await read(CATALOG));
	const groups = await Promise.all(
		index.groups.map(async (group) => ({
			...group,
			practices: await Promise.all(
				group.practices.map(async ({ slug, identity }) => {
					const file = `${path.dirname(CATALOG)}/${group.slug}/${slug}/practice.md`;
					const { kind } = practiceText(group.slug, slug, await read(file));
					return {
						slug,
						kind,
						identity: { domain: "software-engineering", key: slug, ...identity },
					};
				}),
			),
		})),
	);
	return catalogIdentities(JSON.stringify({ ...index, groups }));
}

/** Each contract file and each named chart template, as `reader` gives it. */
const contractFiles = async (reader: (file: string) => Promise<string>, templates: string[]) =>
	new Map(
		await Promise.all(
			[...CONTRACT_FILES, ...templates].map(async (file) => [file, await reader(file)] as const),
		),
	);

const lost = (before: ReadonlySet<string>, after: ReadonlySet<string>) =>
	[...before].filter((name) => !after.has(name));

/** Each thing that `base` promised and `head` takes away. Both map a repository path to its text. */
export function findings(
	base: ReadonlyMap<string, string>,
	head: ReadonlyMap<string, string>,
	routeTree: string,
): string[] {
	const baseOf = (file: string) => contentOf(base, file);
	const headOf = (file: string) => contentOf(head, file);
	const chartBase = parseJson(baseOf(CHART_SCHEMA));
	const chartHead = parseJson(headOf(CHART_SCHEMA));
	return [
		...removedChartValues(chartBase, chartHead).map((name) => `Chart value ${name} is gone`),
		...narrowedChartValues(chartBase, chartHead).map((line) => `Chart value ${line}`),
		...lost(alertNames(baseOf(ALERT_RULES)), alertNames(headOf(ALERT_RULES))).map(
			(name) => `The shipped alert rules lost ${name}`,
		),
		...newlyRequiredSecretKeys(templatesIn(base), templatesIn(head)).map(
			(key) => `The chart now requires the Secret key ${key}`,
		),
		...removedChartValues(
			definitionSchema(baseOf(API_SPEC)),
			definitionSchema(headOf(API_SPEC)),
		).map((name) => `The practice definition lost ${name}`),
		...narrowedChartValues(
			definitionSchema(baseOf(API_SPEC)),
			definitionSchema(headOf(API_SPEC)),
		).map((line) => `The practice definition narrowed ${line}`),
		...lost(problemSlugs(baseOf(PROBLEM_TYPES)), problemSlugs(headOf(PROBLEM_TYPES))).map(
			(slug) => `The problem type ${slug} is gone`,
		),
		...lost(catalogSlugs(baseOf(CATALOG)), catalogSlugs(headOf(CATALOG))).map(
			(name) => `The catalog lost ${name}`,
		),
		...SCRIPT_ENTRY_POINTS.flatMap((file) =>
			lost(exportedNames(baseOf(file)), exportedNames(headOf(file))).map(
				(name) => `${file} no longer exports ${name}`,
			),
		),
		...CLOSED_CONSTANTS.flatMap((name) => {
			const before = closedConstant(baseOf(SCRIPT_CONTRACT), name);
			if (before === undefined) {
				throw new Error(`${SCRIPT_CONTRACT} of the base has no ${name}.`);
			}
			const after = closedConstant(headOf(SCRIPT_CONTRACT), name);
			return before === after
				? []
				: [`The script contract's ${name} changed from ${before} to ${String(after)}`];
		}),
		...DEEP_LINKS.filter((route) => !routeTree.includes(`'${route}'`)).map(
			(route) => `Posted links lead to ${route}, which no route serves`,
		),
	];
}

/**
 * What the gate refuses: each problem, unless the checkout declares the break. A break is declared
 * by a major changeset, which verify-changesets accepts only with its `.migration` fragment.
 */
export async function refusals(
	rootDir: string,
	base: string,
	problems: readonly string[],
): Promise<string[]> {
	if (problems.length === 0 || (await headsForMajorRelease(rootDir, base))) {
		return [];
	}
	return [
		...problems.map((problem) => `${problem}.`),
		`This change breaks what ${base} promised. Keep it, or add a major changeset. See docs/admin/compatibility-policy.mdx.`,
	];
}

async function main(): Promise<void> {
	const { values } = parseArgs({ options: { base: { type: "string" } } });
	if (values.base !== undefined && !/^v\d+\.\d+\.\d+(?:-rc\.\d+)?$/u.test(values.base)) {
		throw new Error("Usage: vp run gate:public-contract [--base vX.Y.Z[-rc.N]]");
	}
	const base =
		values.base ??
		latestStableTag(
			await output("git", ["ls-remote", "--tags", "--refs", "origin", "v*"], { cwd: ROOT }),
		);
	if (majorOf(base) < 1) {
		console.log(`The public contract starts at 1.0.0. The latest release is ${base}.`);
		// A warning only: a cutover can move these files, and it updates the list before 1.0.0.
		const missing = [...CONTRACT_FILES, ROUTE_TREE].filter(
			(file) => !existsSync(path.join(ROOT, file)),
		);
		for (const file of missing) {
			console.log(
				`::warning title=Public contract::${file} is gone. Update the file list in scripts/check-public-contract.ts before 1.0.0.`,
			);
		}
		return;
	}
	// Reading the contract files fetches the base tag that the template listing needs.
	const baseFiles = await contractFiles(async (file) => fileAt(base, file), []);
	const listing = await output("git", ["ls-tree", "--name-only", base, CHART_TEMPLATES], {
		cwd: ROOT,
	});
	const baseTemplates = listing.split("\n").filter((file) => file !== "");
	const headEntries = await readdir(path.join(ROOT, CHART_TEMPLATES));
	const headTemplates = headEntries.map((file) => `${CHART_TEMPLATES}${file}`);
	for (const file of baseTemplates) {
		baseFiles.set(file, await fileAt(base, file));
	}
	const problems = findings(
		baseFiles,
		await contractFiles(async (file) => readFile(path.join(ROOT, file), "utf8"), headTemplates),
		await readFile(path.join(ROOT, ROUTE_TREE), "utf8"),
	);
	const identityErrors = identityBreaks(
		await identitiesAt(async (file) => fileAt(base, file)),
		await identitiesAt(async (file) => readFile(path.join(ROOT, file), "utf8")),
	).map((problem) => `${problem}. No major release waives this (ADR 0130).`);
	const errors = [...identityErrors, ...(await refusals(ROOT, base, problems))];
	for (const error of errors) {
		console.log(`::error title=Public contract::${error}`);
	}
	if (errors.length > 0) {
		process.exitCode = 1;
	} else if (problems.length > 0) {
		console.log(`The change heads for a major release after ${base}, so it can break it.`);
	} else {
		console.log(`Nothing that ${base} promised is gone.`);
	}
}

if (import.meta.main) {
	try {
		await main();
	} catch (error) {
		console.log(`::error::${error instanceof Error ? error.message : String(error)}`);
		process.exitCode = 1;
	}
}
