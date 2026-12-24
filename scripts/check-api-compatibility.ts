/**
 * Fails when `server/openapi.yaml` breaks a client of the previous stable release, from 1.0.0 on.
 *
 * A browser tab keeps the SPA of one release while the server runs the next, and the extension can
 * lag further, so the spec must stay compatible with the latest published release. oasdiff decides
 * what breaks, applies the accepted breaks and reports; this script resolves the base and names the
 * entries that accept nothing. Before 1.0.0 it compares only the operations of the extension, with the
 * newest release candidate. docs/contributor/ci-cd.mdx § API compatibility owns the rules.
 *
 * Usage: vp run gate:api-compatibility [--base vX.Y.Z[-rc.N]]
 */
import { spawnSync } from "node:child_process";
import { mkdtemp, readdir, readFile, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { parseArgs } from "node:util";

import { readChangesets } from "@changesets/read";
import { parse, stringify } from "yaml";

import {
	API_OPERATION_REGISTRY,
	HTTP_METHODS,
	apiOperationClassifications,
	importedOperationIds,
} from "./lib/api-operation-classification.ts";
import { ciToolPin } from "./lib/ci-tool-catalog.ts";
import { asArray, asRecord, asString, parseJson, readJsonFile } from "./lib/json.ts";
import { installPinnedBinary, toolCache } from "./lib/pinned-binary.ts";
import { CAPTURE_LIMIT_BYTES, exitStatus, output, run, succeeds } from "./lib/process.ts";
import { compareVersions, parseVersion } from "./plan-release.ts";

const ROOT = path.resolve(import.meta.dirname, "..");
export const SPEC = "server/openapi.yaml";
export const ACCEPTED_BREAKS = "server/openapi-accepted-breaks";
export const PUBLIC_OPERATIONS = API_OPERATION_REGISTRY;

/**
 * oasdiff rule levels that differ from its defaults. Response enums are open, so a new value is no
 * break. From 1.0.0, a client also keeps every response property and media type that it can read.
 */
const OPEN_RESPONSE_ENUMS = [
	"response-property-enum-value-added info",
	"response-mediatype-enum-value-added info",
];
const STABLE_RESPONSES = [
	"response-optional-property-removed err",
	"response-media-type-name-changed err",
];
/**
 * A removal that breaks the extension, also after a deprecation. From 1.0.0, these levels do not apply:
 * `removedFromContract` finds a removed operation or parameter, and the gate only warns for a request property.
 */
const EXTENSION_REMOVALS = [
	"api-path-removed-with-deprecation err",
	"api-removed-with-deprecation err",
	"request-parameter-removed err",
	"request-parameter-removed-with-deprecation err",
	"request-property-removed err",
];

const OASDIFF_PIN = await ciToolPin("oasdiff");
const OASDIFF_VERSION = OASDIFF_PIN.version;

export async function installOasdiff(): Promise<string> {
	const pin = OASDIFF_PIN;
	return installPinnedBinary({
		cache: toolCache("oasdiff"),
		version: pin.version,
		asset: { name: pin.name, sha256: pin.sha256 },
		url: pin.url.slice(0, -pin.name.length),
		executable: process.platform === "win32" ? "oasdiff.exe" : "oasdiff",
	});
}

/**
 * The ERR-level changes in `oasdiff breaking --format json` output, each as the line that accepts
 * it: oasdiff's GitHub Actions message, `in API <method> <path> <change text>`.
 */
export function breakLines(json: string): string[] {
	return asArray(parseJson(json), "oasdiff output").flatMap((value, index) => {
		const label = `oasdiff change ${index}`;
		const change = asRecord(value, label);
		const { level } = change;
		if (level !== 1 && level !== 2 && level !== 3) {
			throw new TypeError(`${label}.level must be 1, 2 or 3, but is ${String(level)}`);
		}
		const text = asString(change.text, `${label}.text`);
		const operation =
			change.operation === undefined ? "" : asString(change.operation, `${label}.operation`);
		const endpoint = change.path === undefined ? "" : asString(change.path, `${label}.path`);
		return level === 3 ? [`in API ${operation} ${endpoint} ${text}`] : [];
	});
}

/** Each distinct entry is a line that is not blank or a `#` comment. */
function acceptedEntries(file: string): string[] {
	return [
		...new Set(
			file
				.split(/\r?\n/u)
				.map((line) => line.trim())
				.filter((line) => line !== "" && !line.startsWith("#")),
		),
	];
}

/** Keep entries independent in Git; oasdiff receives their union as one temporary ignore file. */
export async function readAcceptedBreaks(directory: string): Promise<string> {
	const entries = await readdir(directory, { withFileTypes: true });
	const files = entries
		.filter((file) => file.name.endsWith(".txt"))
		.toSorted((left, right) => left.name.localeCompare(right.name, "en"));
	const contents: string[] = [];
	for (const file of files) {
		const filename = path.join(directory, file.name);
		if (!file.isFile()) {
			throw new Error(`Accepted break must be a regular file: ${filename}`);
		}
		const content = await readFile(filename, "utf8");
		if (acceptedEntries(content).length > 1) {
			throw new Error(`Keep each accepted break in its own file: ${filename}`);
		}
		contents.push(content);
	}
	return contents.join("\n");
}

/** The newest release tag in `git ls-remote --tags --refs` output, `vX.Y.Z` or with candidates also `vX.Y.Z-rc.N`. */
function newestTag(listing: string, candidates: boolean): string {
	let latest: { tag: string; version: NonNullable<ReturnType<typeof parseVersion>> } | undefined;
	for (const line of listing.split("\n")) {
		const tag = /\trefs\/tags\/(?<tag>v\S+)$/u.exec(line.trim())?.groups?.tag;
		const version = tag === undefined ? undefined : parseVersion(tag.slice(1));
		if (
			tag !== undefined &&
			version !== undefined &&
			(candidates || version.rc === undefined) &&
			(latest === undefined || compareVersions(version, latest.version) > 0)
		) {
			latest = { tag, version };
		}
	}
	if (latest === undefined) {
		throw new Error("origin has no stable vX.Y.Z release tag to compare with");
	}
	return latest.tag;
}

export const latestStableTag = (listing: string): string => newestTag(listing, false);

/** What the gate compares: the release, and whether only the operations that the extension calls. */
export interface Comparison {
	readonly base: string;
	readonly extensionOnly: boolean;
}

/**
 * The API contract starts at 1.0.0. Before it, the gate protects only the extension: each release
 * ships its package, and an installed one does not update itself. An open tab of the web app also
 * meets a newer server, but a reload updates it.
 */
export function comparisonFor(listing: string): Comparison {
	const stable = latestStableTag(listing);
	return majorOf(stable) < 1
		? { base: newestTag(listing, true), extensionOnly: true }
		: { base: stable, extensionOnly: false };
}

/** The spec with only the operations of `ids`. */
export function specOf(spec: string, ids: ReadonlySet<string>): string {
	const root = asRecord(parse(spec), "spec");
	const missing = new Set(ids);
	const paths = Object.entries(asRecord(root.paths, "spec paths")).flatMap(([template, item]) => {
		const kept = Object.entries(asRecord(item, template)).filter(([key, value]) => {
			if (!HTTP_METHODS.has(key)) {
				return true;
			}
			const id = asString(asRecord(value, template).operationId, `${key} ${template} operationId`);
			missing.delete(id);
			return ids.has(id);
		});
		return kept.some(([key]) => HTTP_METHODS.has(key))
			? [[template, Object.fromEntries(kept)] as const]
			: [];
	});
	if (ids.size === 0 || missing.size > 0) {
		throw new Error(
			`The spec lacks operations of the extension: ${[...missing].join(", ") || "all"}`,
		);
	}
	return stringify({ ...root, paths: Object.fromEntries(paths) });
}

export interface Compatibility {
	/** Whether every ERR-level change is accepted. */
	readonly compatible: boolean;
	/** oasdiff's report in `format`. */
	readonly report: string;
	/** Entries that are not the line of a break of this comparison. */
	readonly obsolete: string[];
	/** Faults that oasdiff does not report, each of which fails the gate. */
	readonly problems: string[];
}

/** The major version of a `vX.Y.Z` release tag. */
export const majorOf = (tag: string): number => parseVersion(tag.slice(1))?.major ?? 0;

/**
 * Whether the checkout at `rootDir` heads for a major release after `baseTag`. Before the Version
 * PR, a pending changeset bumps `hephaestus` by `major`. From the Version PR on, it has consumed
 * that changeset and `package.json` carries the higher major. In pre mode, the Version PR moves a
 * consumed changeset to `.changeset/pre/`, and reading it there would keep this true after the release.
 */
export async function headsForMajorRelease(rootDir: string, baseTag: string): Promise<boolean> {
	const changesets = await readChangesets(rootDir);
	if (
		changesets.some(
			({ id, releases }) =>
				!id.startsWith("pre/") &&
				releases.some(({ name, type }) => name === "hephaestus" && type === "major"),
		)
	) {
		return true;
	}
	const root = asRecord(await readJsonFile(path.join(rootDir, "package.json")), "package.json");
	const version = asString(root.version, "package.json version");
	const parsed = parseVersion(version);
	if (parsed === undefined) {
		throw new Error(`package.json version ${version} is not a stable X.Y.Z version`);
	}
	return parsed.major > majorOf(baseTag);
}

/**
 * A break needs a major release, so outside one no entry may accept a break. An obsolete
 * entry accepts nothing, so it does not count. A comment that contains a break's line accepts it
 * too, because oasdiff reads every line, so the file must not hide one there.
 */
function acceptedBreaksProblems(
	file: string,
	baseTag: string,
	breaks: ReadonlySet<string>,
	majorRelease: boolean,
) {
	const problems: string[] = [];
	const accepting = acceptedEntries(file).filter((entry) => breaks.has(entry));
	if (!majorRelease && accepting.length > 0) {
		problems.push(
			`A break needs a major release. ${accepting.length} entries in ${ACCEPTED_BREAKS} accept a break of ${baseTag}. Add a major changeset, or make the change compatible.`,
		);
	}
	const lines = [...breaks].map((line) => line.toLowerCase());
	for (const comment of file.split(/\r?\n/u).filter((line) => line.trim().startsWith("#"))) {
		if (lines.some((line) => comment.toLowerCase().includes(line))) {
			problems.push(
				`A comment accepts a break as an entry would. Reword or delete it: ${comment.trim()}`,
			);
		}
	}
	return problems;
}

/** Each query, header or cookie parameter of an operation. A path variable's name is no contract. */
function parameterLines(operation: string, parameters: readonly unknown[]): string[] {
	return parameters.flatMap((parameter) => {
		const { in: where, name } = asRecord(parameter, `${operation} parameter`);
		return where === "path" ? [] : [`${operation} parameter ${String(where)} ${String(name)}`];
	});
}

/**
 * Each operation and parameter of a parsed spec, as `in API <METHOD> <path>[ parameter <in> <name>]`.
 * The route hides the names of its variables, so renaming one changes nothing here.
 */
function contractLines(spec: unknown): Set<string> {
	const paths = asRecord(asRecord(spec, "spec").paths, "spec paths");
	return new Set(
		Object.entries(paths).flatMap(([template, value]) => {
			const route = template.replaceAll(/\{[^}]*\}/gu, "{}");
			const item = asRecord(value, `path ${template}`);
			const shared = asArray(item.parameters ?? [], `${route} parameters`);
			return Object.entries(item)
				.filter(([method]) => HTTP_METHODS.has(method))
				.flatMap(([method, raw]) => {
					const operation = `in API ${method.toUpperCase()} ${route}`;
					const own = asArray(asRecord(raw, operation).parameters ?? [], operation);
					return [operation, ...parameterLines(operation, [...shared, ...own])];
				});
		}),
	);
}

/**
 * What the base offers and the revision lacks. oasdiff lets an operation or parameter go once the
 * base marks it deprecated, and warns only for a parameter. Here, either one needs a major release.
 */
export function removedFromContract(base: string, revision: string): string[] {
	const kept = contractLines(parse(revision));
	return [...contractLines(parse(base))].filter((line) => !kept.has(line));
}

/** Each `METHOD /path` of `server/public-api-operations.json`. */
export async function readPublicOperations(file: string): Promise<ReadonlySet<string>> {
	return new Set(
		[...apiOperationClassifications(parseJson(await readFile(file, "utf8")))]
			.filter(([, item]) => item.access === "public")
			.map(([operation]) => operation),
	);
}

/**
 * Calls `visit` on every schema node that a public operation's responses reach, inline or through `$ref`, with a
 * label such as `GET /items 200` or `ItemRef.properties.title`. ADR 0103 rules 2 and 3 hold for these nodes.
 */
export function walkPublicResponses(
	spec: unknown,
	operations: ReadonlySet<string>,
	visit: (node: Readonly<Record<string, unknown>>, where: string) => void,
): void {
	const root = asRecord(spec, "spec");
	const schemas = asRecord(asRecord(root.components ?? {}, "components").schemas ?? {}, "schemas");
	const reached = new Set<string>();
	const walk = (node: unknown, where: string): void => {
		if (Array.isArray(node)) {
			for (const [index, child] of node.entries()) {
				walk(child, `${where}[${index}]`);
			}
			return;
		}
		if (node === null || typeof node !== "object") {
			return;
		}
		const record = asRecord(node, where);
		visit(record, where);
		const ref = record.$ref;
		if (typeof ref === "string" && ref.startsWith("#/components/schemas/")) {
			const name = ref.slice("#/components/schemas/".length);
			if (!reached.has(name)) {
				reached.add(name);
				walk(schemas[name], name);
			}
		}
		for (const [key, child] of Object.entries(record)) {
			walk(child, `${where}.${key}`);
		}
	};
	for (const [template, item] of Object.entries(asRecord(root.paths, "spec paths"))) {
		for (const [method, raw] of Object.entries(asRecord(item, template))) {
			const operation = `${method.toUpperCase()} ${template}`;
			if (HTTP_METHODS.has(method) && operations.has(operation)) {
				const responses = asRecord(
					asRecord(raw, operation).responses ?? {},
					`${operation} responses`,
				);
				for (const [status, response] of Object.entries(responses)) {
					walk(response, `${operation} ${status}`);
				}
			}
		}
	}
}

/** Each schema node that a public response reaches and that admits `null` (ADR 0103 rule 2). */
export function nullTypes(spec: unknown, operations: ReadonlySet<string>): string[] {
	const found: string[] = [];
	walkPublicResponses(spec, operations, (node, where) => {
		const { type } = node;
		if (type === "null" || (Array.isArray(type) && type.includes("null"))) {
			found.push(where);
		}
	});
	return found;
}

/** The component schemas that a public response reaches, by name. */
function publicComponents(
	spec: unknown,
	operations: ReadonlySet<string>,
): Map<string, Readonly<Record<string, unknown>>> {
	const schemas = asRecord(
		asRecord(asRecord(spec, "spec").components ?? {}, "components").schemas ?? {},
		"schemas",
	);
	const reached = new Map<string, Readonly<Record<string, unknown>>>();
	walkPublicResponses(spec, operations, (node, where) => {
		if (Object.hasOwn(schemas, where)) {
			reached.set(where, node);
		}
	});
	return reached;
}

const listed = (
	node: Readonly<Record<string, unknown>>,
	key: "enum" | "examples",
): unknown[] | undefined => (Array.isArray(node[key]) ? node[key] : undefined);

/**
 * What ADR 0103 rule 3 forbids within a major release, for the enums that a public response reaches in the base: a
 * new value of a closed enum (`enum`), an open enum (`examples`) that becomes closed, and a known value of an open
 * enum that goes away. oasdiff sees none of them: response enums are open for it, and it ignores `examples`.
 */
export function enumChanges(
	base: unknown,
	revision: unknown,
	operations: ReadonlySet<string>,
): string[] {
	const after = publicComponents(revision, operations);
	const problems: string[] = [];
	for (const [name, before] of publicComponents(base, operations)) {
		const now = after.get(name);
		if (now === undefined) {
			continue;
		}
		const closed = listed(before, "enum");
		const open = listed(before, "examples");
		const closedNow = listed(now, "enum");
		if (closed !== undefined && closedNow === undefined) {
			problems.push(
				`The closed enum ${name} becomes open. A closed enum changes only in a major release.`,
			);
		} else if (closed !== undefined && closedNow !== undefined) {
			const added = closedNow.filter((value) => !closed.includes(value));
			if (added.length > 0) {
				problems.push(
					`The closed enum ${name} gains ${added.join(", ")}. A closed enum changes only in a major release.`,
				);
			}
		} else if (open !== undefined && closed === undefined) {
			if (closedNow === undefined) {
				const gone = open.filter((value) => !(listed(now, "examples") ?? []).includes(value));
				if (gone.length > 0) {
					problems.push(
						`The open enum ${name} drops the known values ${gone.join(", ")}. Keep them until a major release.`,
					);
				}
			} else {
				problems.push(
					`The open enum ${name} becomes closed. Keep it open: a client of the base accepts other values.`,
				);
			}
		}
	}
	return problems;
}

function oasdiffBreaking(oasdiff: string, args: readonly string[], cwd: string) {
	const result = spawnSync(oasdiff, ["breaking", ...args], {
		cwd,
		encoding: "utf8",
		maxBuffer: CAPTURE_LIMIT_BYTES,
	});
	if (result.error !== undefined) {
		throw result.error;
	}
	return result;
}

/** `base` and `revision` are paths from `cwd`, which is also where oasdiff looks for `.oasdiff.*`. */
export async function compareSpecs(options: {
	oasdiff: string;
	base: string;
	/** The release tag that `base` was read from. */
	baseTag: string;
	/** Whether the change heads for a major release after `baseTag`, which may break it. */
	majorRelease: boolean;
	/** Whether the contract of 1.0.0 does not hold yet. An optional response property may then go. */
	extensionOnly?: boolean;
	revision: string;
	/** The directory of independent accepted-break files. */
	acceptedBreaks: string;
	/** The public operations, `METHOD /path`, that ADR 0103 holds to its rules. */
	publicOperations: ReadonlySet<string>;
	format: "githubactions" | "text";
	cwd: string;
}): Promise<Compatibility> {
	const {
		oasdiff,
		base,
		baseTag,
		majorRelease,
		extensionOnly = false,
		revision,
		acceptedBreaks,
		publicOperations,
		format,
		cwd,
	} = options;
	const directory = await mkdtemp(path.join(tmpdir(), "api-compatibility-levels-"));
	try {
		const levels = path.join(directory, "levels.txt");
		await writeFile(
			levels,
			`${[...OPEN_RESPONSE_ENUMS, ...(extensionOnly ? EXTENSION_REMOVALS : STABLE_RESPONSES)].join("\n")}\n`,
		);
		const severity = ["--severity-levels", levels];
		const all = oasdiffBreaking(oasdiff, [base, revision, ...severity, "--format", "json"], cwd);
		if (all.status !== 0) {
			throw new Error(`oasdiff exited with ${exitStatus(all.status, all.signal)}:\n${all.stderr}`);
		}
		const breaks = new Set(breakLines(all.stdout));
		const file = await readAcceptedBreaks(path.resolve(cwd, acceptedBreaks));
		const ignored = path.join(directory, "accepted-breaks.txt");
		await writeFile(ignored, file);
		const gate = oasdiffBreaking(
			oasdiff,
			[
				base,
				revision,
				...severity,
				"--err-ignore",
				ignored,
				"--fail-on",
				"ERR",
				"--format",
				format,
			],
			cwd,
		);
		if (gate.status !== 0 && gate.status !== 1) {
			throw new Error(
				`oasdiff exited with ${exitStatus(gate.status, gate.signal)}:\n${gate.stderr}`,
			);
		}
		const changes: string[] = [];
		if (!majorRelease) {
			const before = await readFile(path.resolve(cwd, base), "utf8");
			const after = await readFile(path.resolve(cwd, revision), "utf8");
			changes.push(
				...removedFromContract(before, after).map(
					(line) => `A removal needs a major release, also after a deprecation. Keep it: ${line}`,
				),
				...enumChanges(parse(before), parse(after), publicOperations),
			);
		}
		return {
			compatible: gate.status === 0,
			report: `${gate.stdout}${gate.stderr}`,
			obsolete: acceptedEntries(file).filter((entry) => !breaks.has(entry)),
			problems: [...acceptedBreaksProblems(file, baseTag, breaks, majorRelease), ...changes],
		};
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
}

/** A file at `tag`. A CI checkout has one commit and no tags, so the tag is fetched on demand. */
export async function fileAt(tag: string, file: string): Promise<string> {
	const object = `${tag}:${file}`;
	if (!(await succeeds("git", ["cat-file", "-e", object], { cwd: ROOT }))) {
		const shallow = await output("git", ["rev-parse", "--is-shallow-repository"], { cwd: ROOT });
		await run(
			"git",
			[
				"fetch",
				"--quiet",
				"--no-tags",
				...(shallow.trim() === "true" ? ["--depth=1"] : []),
				"origin",
				`refs/tags/${tag}:refs/tags/${tag}`,
			],
			{ cwd: ROOT },
		);
	}
	return output("git", ["show", object], { cwd: ROOT });
}

/** The operations that the extension of a release calls, from its code. `fileAt` has fetched the tag. */
async function extensionOperations(tag: string): Promise<ReadonlySet<string>> {
	const listing = await output(
		"git",
		[
			"grep",
			"--name-only",
			"--fixed-strings",
			"sdk.gen",
			tag,
			"--",
			"extension/src",
			":!extension/src/api",
			":!extension/src/testing",
			":!*.test.ts",
			":!*.test.tsx",
		],
		{ cwd: ROOT },
	);
	const ids = new Set<string>();
	for (const object of listing.split("\n").filter(Boolean)) {
		const source = await output("git", ["show", object], { cwd: ROOT });
		for (const id of importedOperationIds(object, source)) {
			ids.add(id);
		}
	}
	return ids;
}

/** Whether the checkout keeps what the release offers. It prints what breaks. */
async function keepsRelease(
	{ base, extensionOnly }: Comparison,
	publicOperations: ReadonlySet<string>,
): Promise<boolean> {
	const directory = await mkdtemp(path.join(tmpdir(), "api-compatibility-base-"));
	try {
		const baseSpec = path.join(directory, `openapi-${base}.yaml`);
		const released = await fileAt(base, SPEC);
		await writeFile(
			baseSpec,
			extensionOnly ? specOf(released, await extensionOperations(base)) : released,
		);
		console.log(
			`Comparing ${extensionOnly ? "the operations of the extension" : "every operation"} in ${SPEC} with ${base} (oasdiff ${OASDIFF_VERSION}).`,
		);
		// Before 1.0.0, a deliberate break needs an accepted entry and no major release.
		const majorRelease = extensionOnly || (await headsForMajorRelease(ROOT, base));
		if (majorRelease && !extensionOnly) {
			console.log(`The change heads for a major release after ${base}, so it can break it.`);
		}
		const { compatible, report, obsolete, problems } = await compareSpecs({
			oasdiff: await installOasdiff(),
			base: baseSpec,
			baseTag: base,
			majorRelease,
			extensionOnly,
			// Relative, so that each annotation names the file in the checkout.
			revision: SPEC,
			acceptedBreaks: ACCEPTED_BREAKS,
			publicOperations,
			format: process.env.GITHUB_ACTIONS === "true" ? "githubactions" : "text",
			cwd: ROOT,
		});
		console.log(report.trimEnd());
		if (obsolete.length > 0) {
			console.log(
				`::warning title=Obsolete accepted breaks::${obsolete.length} entries in ${ACCEPTED_BREAKS} accept no break against ${base}. Remove them:`,
			);
			console.log(obsolete.map((entry) => `  ${entry}`).join("\n"));
		}
		for (const problem of problems) {
			console.log(`::error title=API contract::${problem}`);
		}
		const kept = compatible && problems.length === 0;
		if (!kept) {
			console.log(
				`::error title=Breaking API change::${SPEC} can break a client of ${base}. Make the change compatible, or accept a deliberate break in ${ACCEPTED_BREAKS}. See docs/contributor/ci-cd.mdx § API compatibility.`,
			);
		}
		return kept;
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
}

async function main(): Promise<void> {
	const { values } = parseArgs({ options: { base: { type: "string" } } });
	if (
		values.base !== undefined &&
		(!values.base.startsWith("v") || parseVersion(values.base.slice(1)) === undefined)
	) {
		throw new Error("Usage: vp run gate:api-compatibility [--base vX.Y.Z[-rc.N]]");
	}
	const publicOperations = await readPublicOperations(path.join(ROOT, PUBLIC_OPERATIONS));
	const nulls = nullTypes(parse(await readFile(path.join(ROOT, SPEC), "utf8")), publicOperations);
	for (const where of nulls) {
		console.log(
			`::error title=API contract::A public response leaves out a missing value instead of sending null (ADR 0103 rule 2): ${where}`,
		);
	}
	const comparison =
		values.base === undefined
			? comparisonFor(
					await output("git", ["ls-remote", "--tags", "--refs", "origin", "v*"], { cwd: ROOT }),
				)
			: { base: values.base, extensionOnly: false };
	if (!(await keepsRelease(comparison, publicOperations)) || nulls.length > 0) {
		process.exitCode = 1;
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
