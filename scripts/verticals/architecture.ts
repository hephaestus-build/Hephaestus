import type { Sources } from "./plan.ts";
import type { Names } from "./references.ts";

// The proof consumes each expression as one token, before its literals.
export const referenceExpression = new RegExp(
	[
		/within\(type, (?:CONVERSATION|MENTOR)\)/u,
		/(?:c|javaClass)\.getPackageName\(\)\.startsWith\((?:BASE_PACKAGE \+ )?"[\w.]+"\)/u,
		/(?:DELIVERY|PRACTICES_SPI|CONVERSATION|PRACTICES_REVIEW|INTEGRATION) \+ "[\w.]+"/u,
		/Set\.of\(DELIVERY(?:, MENTOR)?\)/u,
		/\(origin\.getPackageName\(\) \+ "\."\)\.startsWith\(prefix\)/u,
		/"package [\w.]+; "|"[\w.]+\[[\w.|]+\]\.\."/u,
	]
		.map((pattern) => pattern.source)
		.join("|"),
	"u",
);

function within(pkg: string, parent: string) {
	return pkg === parent || pkg.startsWith(`${parent}.`);
}

// A move may prepend an owner or rename the declared module. Check both
// directions so an exemption cannot acquire unrelated classes.
function projections(move: Names, pkg: string, descendants: boolean) {
	const roots = new Set<string>();
	const matches = (name: string, parent: string) =>
		descendants ? within(name, parent) : name === parent;
	for (const type of move.unchanged) {
		if (matches(type.slice(0, type.lastIndexOf(".")), pkg)) {
			roots.add(pkg);
			break;
		}
	}
	for (const [from, to] of move.types) {
		if (!matches(from.slice(0, from.lastIndexOf(".")), pkg)) {
			continue;
		}
		const module = from.slice(move.root.length + 1).split(".")[0] ?? "";
		const renamed = move.modules.get(module);
		if (
			!to.endsWith(from.slice(move.root.length)) &&
			(renamed === undefined ||
				to !== `${move.root}.${renamed}${from.slice(move.root.length + 1 + module.length)}`)
		) {
			return;
		}
		roots.add(to.slice(0, to.length - (from.length - pkg.length)));
	}
	if (roots.size === 0) {
		return;
	}
	for (const root of roots) {
		for (const type of move.unchanged) {
			const name = type.slice(0, type.lastIndexOf("."));
			if (matches(name, root) && !matches(name, pkg)) {
				return;
			}
		}
		for (const [from, to] of move.types) {
			if (
				matches(to.slice(0, to.lastIndexOf(".")), root) &&
				!matches(from.slice(0, from.lastIndexOf(".")), pkg)
			) {
				return;
			}
		}
	}
	return [...roots].toSorted();
}

function unchangedConstants(source: string, constant: string, pkg: string, move: Names) {
	const uses = [...source.matchAll(new RegExp(String.raw`\b${constant}\b`, "gu"))];
	const names = [...source.matchAll(new RegExp(String.raw`\b${constant}\s*\+\s*"([\w.]+)"`, "gu"))];
	return (
		names.length > 0 &&
		names.length + 1 === uses.length &&
		names.every((match) => move.unchanged.has(`${pkg}.${match[1] ?? ""}`))
	);
}

export function architectureReference(
	file: string,
	source: string,
	text: string,
	index: number,
	pkg: string,
	move: Names,
) {
	return (
		projectedReference(file, source, text, index, pkg, move) ??
		exactPattern(move, text, pkg, source.slice(0, index))
	);
}

const packageOf = (type: string) => type.slice(0, type.lastIndexOf("."));

// Null if the pattern has no fixed package, for example because it joins a slice or a set to one.
function matcher(root: string, key: string, before: string) {
	const open = key.endsWith("..");
	const name = open ? key.slice(0, -2) : key;
	if (/^\.\.\w+(?:\.\w+)*$/u.test(name)) {
		const suffix = name.slice(1);
		return (pkg: string) => (open ? `.${pkg}.`.includes(`${suffix}.`) : pkg.endsWith(suffix));
	}
	const relative = name.startsWith(".") && before.endsWith("BASE_PACKAGE + ");
	const pkg = relative ? root + name : name;
	if (!pkg.startsWith(`${root}.`) || !/^\w+(?:\.\w+)*$/u.test(pkg)) {
		return null;
	}
	return (other: string) => within(other, pkg);
}

export interface Matches {
	readonly gained: number;
	readonly lost: number;
}

// A package that stays can receive classes, and then a rule or an exemption covers more than before.
// Null if the pattern is more than one package name.
export function changedMatches(
	move: Names,
	text: string,
	edited: string,
	before: string,
): Matches | null {
	const old = matcher(move.root, text.slice(1, -1), before);
	const next = matcher(move.root, edited.slice(1, -1), before);
	if (old === null || next === null) {
		return null;
	}
	let gained = 0;
	let lost = 0;
	const moves = [...move.types, ...[...move.unchanged].map((type) => [type, type] as const)];
	for (const [from, to] of moves) {
		const was = old(packageOf(from));
		const is = next(packageOf(to));
		gained += Number(is && !was);
		lost += Number(was && !is);
	}
	return { gained, lost };
}

// Whether a slice, a set, a wildcard segment, an escaped expression or a joined prefix names a package that
// moves. The plan cannot read these patterns.
export function namesMovedPackage(
	root: string,
	text: string,
	exists: (name: string) => boolean,
	moves: (name: string) => boolean,
) {
	const key = text.slice(1, -1).replaceAll(String.raw`\\.`, ".");
	if (!/[()[\]|*]|\.\.|^\.|\.$/u.test(key) || /\s/u.test(key)) {
		return false;
	}
	for (const [name] of key.replaceAll(`${root}.`, ".").matchAll(/[a-z]\w*(?:\.[a-z]\w*)*/gu)) {
		let pkg = `${root}.${name}`;
		while (pkg !== root && !exists(pkg)) {
			pkg = pkg.slice(0, pkg.lastIndexOf("."));
		}
		if (pkg !== root && moves(pkg)) {
			return true;
		}
	}
	return false;
}

// A destination package can also receive classes that the pattern never matched.
// List the packages that hold exactly the classes matched before the move. Refuse
// a package that mixes them with other classes, because no pattern can split it.
function exactPattern(move: Names, text: string, pkg: string, before: string) {
	const key = text.slice(1, -1);
	const short = pkg.slice(move.root.length + 1);
	const wildcard = key === `..${short}..` || key === `..${short}`;
	const relative = key === `.${short}..` && before.endsWith("BASE_PACKAGE + ");
	if (!wildcard && !relative && key !== `${pkg}..`) {
		return;
	}
	const open = key.endsWith("..");
	const matches = (name: string) => {
		if (!wildcard) {
			return within(name, pkg);
		}
		return open ? `.${name}.`.includes(`.${short}.`) : name.endsWith(`.${short}`);
	};
	const inside = new Set<string>();
	const outside = new Set<string>();
	for (const type of move.unchanged) {
		(matches(packageOf(type)) ? inside : outside).add(packageOf(type));
	}
	for (const [from, to] of move.types) {
		(matches(packageOf(from)) ? inside : outside).add(packageOf(to));
	}
	if (
		inside.size === 0 ||
		[...inside].some((name) => outside.has(name)) ||
		(wildcard && [...outside].some(matches))
	) {
		return;
	}
	const remaining = wildcard ? [...inside].filter((name) => !matches(name)) : [...inside];
	if (remaining.length === 0) {
		return { from: text, to: text };
	}
	const arms = open ? cover(move.root, remaining, [...outside]) : remaining.toSorted();
	if (wildcard) {
		return { from: text, to: `"[${[key, ...arms].join("|")}]"` };
	}
	const names = arms.map((arm) => arm.slice(move.root.length + 1));
	const [only = ""] = names;
	if (names.length === 1) {
		return { from: text, to: text.replace(`${short}..`, only) };
	}
	return { from: text, to: text.replace(`${short}..`, `[${names.join("|")}]`) };
}

// Use a whole branch where it holds no other class, and a single package elsewhere.
function cover(branch: string, inside: string[], outside: string[]): string[] {
	const names = inside.filter((name) => within(name, branch));
	if (names.length === 0) {
		return [];
	}
	if (!outside.some((name) => within(name, branch))) {
		return [`${branch}..`];
	}
	const children = new Set(
		names
			.filter((name) => name !== branch)
			.map((name) => `${branch}.${name.slice(branch.length + 1).split(".")[0] ?? ""}`),
	);
	return [
		...(names.includes(branch) ? [branch] : []),
		...[...children].toSorted().flatMap((child) => cover(child, names, outside)),
	];
}

function projectedReference(
	file: string,
	source: string,
	text: string,
	index: number,
	pkg: string,
	move: Names,
) {
	const key = text.slice(1, -1);
	const before = source.slice(0, index);
	const keep = { from: text, to: text };
	const short = pkg.slice(move.root.length + 1);
	if (
		short === "workspace" &&
		move.modules.get(short) === "workspaces" &&
		(["..workspace..", `${pkg}..`].includes(key) ||
			(key === ".workspace.." && before.endsWith("BASE_PACKAGE + ")))
	) {
		return renamedPattern(move, text, short, "workspaces");
	}
	if (key === `..${short}..` && projections(move, pkg, true)) {
		return wildcardPattern(move, text, short);
	}

	function fixedReference() {
		// These are source parser fixtures. The module of the pretend caller
		// matters to the negative control, not the location of its descendants.
		if (
			text.includes(`package ${pkg};`) &&
			before.endsWith("parse(") &&
			(file.endsWith("/MetricOwnershipArchTest.java") ||
				file.endsWith("/ProviderCouplingArchTest.java")) &&
			[...move.unchanged].some((type) => type.startsWith(`${pkg}.`))
		) {
			return keep;
		}

		if (
			file.endsWith("/MetricOwnershipArchTest.java") &&
			before.endsWith("parse(") &&
			text === `"package ${pkg}; "` &&
			short === "agent" &&
			move.modules.get(short) === "agentruns"
		) {
			return { from: text, to: text.replace(pkg, `${move.root}.agentruns`) };
		}
		if (
			file.endsWith("/ExternalVendorImportAllowlistTest.java") &&
			(key === `${move.root}.integration` ||
				(key === ".core.." && before.endsWith("INTEGRATION + ")))
		) {
			return vendorPattern(source, move);
		}
		if (file.endsWith("/WorkPlaceComposerBoundaryArchTest.java") && key === `.${short}.`) {
			const constant = /\b(?<name>\w+) = BASE_PACKAGE \+ $/u.exec(before)?.[1];
			if (constant !== undefined && unchangedConstants(source, constant, pkg, move)) {
				return keep;
			}
		}
		return null;
	}
	const fixed = fixedReference();
	if (fixed) {
		return fixed;
	}
	const exact =
		file.endsWith("/MentoringLogFieldArchitectureTest.java") &&
		before.endsWith("BASE_PACKAGE + ") &&
		key === `.${short}`;
	const roots = projections(move, pkg, !exact);
	if (!roots || roots.length < 2) {
		return;
	}
	// A split can leave a private implementation in a new package. Only
	// published ports belong in the mentoring dependency exceptions.
	const aliases = roots
		.filter(
			(root) =>
				!exact ||
				root === pkg ||
				[...(move.create ?? [])].some(
					([path, metadata]) =>
						path.endsWith(`/java/${root.replaceAll(".", "/")}/package-info.java`) &&
						metadata.includes("NamedInterface"),
				),
		)
		.map((root) => root.slice(move.root.length + 1));
	if (exact && aliases.length === 1 && aliases.includes(short)) {
		return keep;
	}
	if (
		exact ||
		(key === `.${short}..` && before.endsWith("BASE_PACKAGE + ")) ||
		key === `${pkg}..`
	) {
		return { from: text, to: text.replace(short, `[${aliases.join("|")}]`) };
	}
	return predicate(file, source, text, index, move, aliases, short);
}

function predicate(
	file: string,
	source: string,
	text: string,
	index: number,
	move: Names,
	aliases: string[],
	short: string,
) {
	const before = source.slice(0, index);
	const key = text.slice(1, -1);
	if (
		file.endsWith("/MultiTenancyArchitectureTest.java") &&
		key === ".core.auth" &&
		before.endsWith("CORE_AUTH_PACKAGE = BASE_PACKAGE + ") &&
		aliases.length === 2 &&
		aliases.includes("accounts.core.auth")
	) {
		// Only the sign-in endpoints need the exemption. Retained instance
		// administrators already have a separate authority check.
		return { from: text, to: '".accounts.core.auth"' };
	}
	if (
		file.endsWith("/MentorCoreArchTest.java") &&
		key === ".conversation" &&
		before.endsWith("CONVERSATION = BASE_PACKAGE + ")
	) {
		const from = "within(type, CONVERSATION)";
		if (aliases.includes(short) && source.includes(from)) {
			return {
				from,
				to: [
					from,
					...aliases
						.filter((name) => name !== short)
						.map((name) => `within(type, BASE_PACKAGE + ".${name}")`),
				].join(" || "),
			};
		}
	}
	const expression = referenceExpression.exec(
		source.slice(Math.max(0, index - 60), index + text.length + 1),
	)?.[0];
	if (
		expression !== undefined &&
		expression.endsWith(`${text})`) &&
		aliases.includes(short) &&
		((file.endsWith("/RuntimeRoleBoundaryTest.java") && key === `${move.root}.core.auth`) ||
			(file.endsWith("/CodeQualityTest.java") && key === ".core.privacy"))
	) {
		return {
			from: expression,
			to: aliases.map((name) => expression.replace(text, text.replace(short, name))).join(" || "),
		};
	}
	return null;
}

// A classpath suite lookup is safe only while each implementation and
// the contract itself stay under the scanned package.
export function testFixture(
	file: string,
	source: string,
	index: number,
	name: string,
	files: Sources,
	move: Names,
) {
	const before = source.slice(0, index);
	if (
		file.endsWith("/core/database/TransactionDurationsTest.java") &&
		before.endsWith("assertThat(TransactionDurations.boundary(") &&
		name === `${move.root}.integration.SyncJobService.completeJob` &&
		/^\)\)\s*\.isEqualTo\("SyncJobService\.completeJob"\)/u.test(
			source.slice(index + name.length + 2),
		)
	) {
		return true;
	}
	if (
		!file.endsWith("/integration/core/conformance/RegisteredRolesIntegrationTest.java") ||
		!before.endsWith("discoverSuites(InlineFeedbackContract.class, ") ||
		name !== `${move.root}.integration`
	) {
		return false;
	}
	const prefix = file.slice(0, file.indexOf("integration/core/conformance/"));
	const scan = `${prefix}integration/`;
	const suites = [...files].filter(
		([path, body]) => path.startsWith(scan) && /\bInlineFeedbackContract\b/u.test(body),
	);
	return (
		suites.some(([path]) => path.endsWith("/InlineFeedbackContract.java")) &&
		suites.every(([path]) => (move.paths.get(path) ?? path).startsWith(scan))
	);
}

function wildcardPattern(move: Names, text: string, short: string) {
	const matches = (type: string) => type.includes(`.${short}.`);
	const [parent] = short.split(".");
	const replacement = move.modules.get(parent ?? "");
	const renamed = replacement === undefined ? undefined : short.replace(parent ?? "", replacement);
	if ([...move.types].every(([from, to]) => matches(from) === matches(to))) {
		return { from: text, to: text };
	}
	if (renamed === undefined || renamed.includes("?")) {
		return;
	}
	const root = `${move.root}.${renamed}`;
	const projected = (type: string) => matches(type) || within(type, root);
	if (
		[...move.unchanged].some((type) => matches(type) !== projected(type)) ||
		[...move.types].some(([from, to]) => matches(from) !== projected(to))
	) {
		return;
	}
	return { from: text, to: `"[..${short}..|${root}..]"` };
}

// Renamed roots also receive unrelated packages. Match the root itself
// and only the branches that belonged to it before the rename.
function renamedPattern(move: Names, text: string, oldName: string, newName: string) {
	const pkg = `${move.root}.${oldName}`;
	const renamed = `${move.root}.${newName}`;
	const branches = new Set<string>();
	for (const [from, to] of move.types) {
		if (!within(from, pkg)) {
			continue;
		}
		if (to !== renamed + from.slice(pkg.length)) {
			return;
		}
		const path = to.slice(renamed.length + 1).split(".");
		if (path.length > 1) {
			branches.add(`${newName}.${path[0] ?? ""}`);
		}
	}
	const wildcard = text.startsWith('"..');
	const matches = (type: string, after: boolean) => {
		const name = type.slice(0, type.lastIndexOf("."));
		if (wildcard ? `${name}.`.includes(`.${oldName}.`) : within(name, pkg)) {
			return true;
		}
		return (
			after &&
			(name === renamed || [...branches].some((branch) => within(name, `${move.root}.${branch}`)))
		);
	};
	if (
		[...move.unchanged].some((type) => matches(type, false) !== matches(type, true)) ||
		[...move.types].some(([from, to]) => matches(from, false) !== matches(to, true))
	) {
		return;
	}
	// Anchor the new arms even for a wildcard. The old wildcard also matches
	// integration.scm.workspace, which has no relation to the renamed module.
	const arms = [newName, ...[...branches].toSorted().map((branch) => `${branch}..`)];
	if (wildcard) {
		return {
			from: text,
			to: `"[..${oldName}..|${arms.map((arm) => `${move.root}.${arm}`).join("|")}]"`,
		};
	}
	return { from: text, to: text.replace(`${oldName}..`, `[${oldName}..|${arms.join("|")}]`) };
}

// Leaving integration.core or identity does not turn a type into an adapter.
// Only carry the exemption to the branches that actually had it.
function vendorPattern(source: string, move: Names) {
	const original = 'INTEGRATION + ".."';
	if (
		!source.includes(`not(resideInAPackage(${original}))`) ||
		!source.includes('INTEGRATION + ".core..", INTEGRATION + ".identity.."')
	) {
		return;
	}
	const base = `${move.root}.integration`;
	const adapter = (name: string) =>
		name !== base &&
		within(name, base) &&
		!within(name, `${base}.core`) &&
		!within(name, `${base}.identity`);
	const branches = new Set<string>();
	for (const [from, to] of move.types) {
		const name = from.slice(0, from.lastIndexOf("."));
		if (!adapter(name)) {
			continue;
		}
		const branch = name.slice(base.length + 1).split(".")[0];
		if (
			!["chat", "docs", "submission"].includes(branch ?? "") ||
			!to.endsWith(from.slice(move.root.length))
		) {
			return;
		}
		branches.add(to.slice(0, to.length - from.length + base.length + 1 + (branch?.length ?? 0)));
	}
	const changes = (from: string, to: string) => {
		const name = to.slice(0, to.lastIndexOf("."));
		return (
			adapter(from.slice(0, from.lastIndexOf("."))) !==
			(adapter(name) || [...branches].some((branch) => within(name, branch)))
		);
	};
	if (
		[...move.unchanged].some((type) => changes(type, type)) ||
		[...move.types].some(([from, to]) => changes(from, to))
	) {
		return;
	}
	const to =
		branches.size === 0 ? original : `"[${[base, ...[...branches].toSorted()].join("|")}].."`;
	return { from: original, to };
}

type Reference = (surface: string, file: string, name: string, from?: string, to?: string) => void;

// Spring context assignments and repair methods omit the base package.
// Resolve only the outer type and preserve the nested class or method suffix.
export function relativeArchitectureType(key: string) {
	return /^(?<owner>(?:[a-z]\w*\.)+[A-Z]\w*)(?:\$\w+)*(?:\.\w+)?$/u.exec(key)?.groups?.owner;
}

function relativeReference(
	file: string,
	key: string,
	text: string,
	move: Names,
	reference: Reference,
) {
	const owner = relativeArchitectureType(key);
	if (owner === undefined || owner.startsWith(`${move.root}.`)) {
		return false;
	}
	const type = `${move.root}.${owner}`;
	const target = move.types.get(type);
	if (target !== undefined) {
		reference(
			"ArchUnit type",
			file,
			key,
			text,
			text.replace(owner, target.slice(move.root.length + 1)),
		);
		return true;
	}
	if (
		(file.endsWith("/AfterCommitRepairArchTest.java") ||
			file.endsWith("/SpringTestContextArchitectureTest.java")) &&
		!move.unchanged.has(type)
	) {
		reference("unresolved ArchUnit type", file, key);
		return true;
	}
	return false;
}

// These references can use an unchanged prefix or a pattern from a previous
// plan, so a lookup by the whole literal cannot see all of their changes.
export function architectureLiteral(
	file: string,
	source: string,
	text: string,
	index: number,
	move: Names,
	reference: Reference,
) {
	const before = source.slice(0, index);
	const key = text.slice(1, -1);
	const record = (from?: string, to?: string) => reference("ArchUnit package", file, key, from, to);
	if (
		relativeReference(file, key, text, move, reference) ||
		singlePattern(key, before, text, move, record) ||
		alternativesPattern(key, before, text, move, record)
	) {
		return true;
	}
	const composer = file.endsWith("/WorkPlaceComposerBoundaryArchTest.java");
	const workPlace = composer || file.endsWith("/WorkPlaceDecisionArchitectureTest.java");
	if (workPlace && composerScope(source, key, before, text, move, record)) {
		return true;
	}
	const mentor = file.endsWith("/MentorCoreArchTest.java");
	if (mentor && key === ".conversation" && before.endsWith("CONVERSATION = BASE_PACKAGE + ")) {
		return conversationScope(source, move, text, record);
	}
	if (
		((mentor && key === ".mentor") || (composer && key === ".mentor.")) &&
		before.endsWith("MENTOR = BASE_PACKAGE + ")
	) {
		return mentorScope(source, move, composer, record);
	}
	if (!workPlace) {
		return false;
	}
	const constant =
		/private static final String (?<name>CONVERSATION|PRACTICES_SPI|PRACTICES_REVIEW|INTEGRATION|DELIVERY) = BASE_PACKAGE \+ $/u.exec(
			before,
		)?.[1];
	if (constant === undefined || !/^\.[\w.]+\.$/u.test(key)) {
		return false;
	}
	return exactNames(source, constant, move, text, record);
}

type RecordEdit = (from?: string, to?: string) => void;

function composerScope(
	source: string,
	key: string,
	before: string,
	text: string,
	move: Names,
	record: RecordEdit,
) {
	if (!before.endsWith("COMPOSER = BASE_PACKAGE + ") || !/^\.agent\.composer\.?$/u.test(key)) {
		return false;
	}
	const target = unnamedOutliers(source, move, `${move.root}.agent.composer`);
	if (target === undefined) {
		record();
	} else {
		record(text, text.replace("agent.composer", target.slice(move.root.length + 1)));
	}
	return true;
}

// The constant can follow the package when every class that the test names goes
// to one destination. A class that leaves for another owner must not be named.
function unnamedOutliers(source: string, move: Names, pkg: string) {
	const named = new Set<string>();
	for (const [from, to] of move.types) {
		const name = from.slice(pkg.length + 1);
		if (
			within(from, pkg) &&
			new RegExp(String.raw`\b${name.split(".")[0] ?? ""}\b`, "u").test(source)
		) {
			if (!to.endsWith(`.${name}`)) {
				return;
			}
			named.add(to.slice(0, -name.length - 1));
		}
	}
	const [target] = named;
	return named.size === 1 && ![...move.unchanged].some((type) => within(type, pkg))
		? target
		: undefined;
}

function singlePattern(key: string, before: string, text: string, move: Names, record: RecordEdit) {
	// The single-destination lookup cannot see wildcard matches in other
	// branches, or unrelated packages arriving under a renamed root.
	if (
		move.modules.get("account") === "accounts" &&
		((key === "..account.." && /resideIn(?:A|Any)Package\([^()]*$/u.test(before)) ||
			(key === ".account.." && before.endsWith("BASE_PACKAGE + ")))
	) {
		const edit = renamedPattern(move, text, "account", "accounts");
		record(edit?.from, edit?.to);
		return true;
	}
	if (["..activity..", "..conversation..", "..workspace.adapter.."].includes(key)) {
		const short = key.slice(2, -2);
		if ([...move.types.keys()].some((type) => within(type, `${move.root}.${short}`))) {
			const edit = wildcardPattern(move, text, short);
			record(edit?.from, edit?.to);
			return true;
		}
	}
	return false;
}

function alternativesPattern(
	key: string,
	before: string,
	text: string,
	move: Names,
	record: RecordEdit,
) {
	const pattern = /^(?<prefix>[\w.]+)\[(?<roots>[\w.|]+)\]\.\.$/u.exec(key);
	if (
		pattern &&
		(pattern[1] === `${move.root}.` || (pattern[1] === "." && before.endsWith("BASE_PACKAGE + ")))
	) {
		const result = new Set<string>();
		for (const name of (pattern[2] ?? "").split("|")) {
			const aliases = projections(move, `${move.root}.${name}`, true);
			if (!aliases) {
				record();
				return true;
			}
			for (const alias of aliases) {
				result.add(alias.slice(move.root.length + 1));
			}
		}
		record(text, `"${pattern[1]}[${[...result].toSorted().join("|")}].."`);
		return true;
	}
	return false;
}

function conversationScope(source: string, move: Names, text: string, record: RecordEdit) {
	const roots = projections(move, `${move.root}.conversation`, true);
	if (roots && roots.length > 1 && !roots.includes(`${move.root}.conversation`)) {
		const [first, ...rest] = roots;
		const expression = "within(type, CONVERSATION)";
		if (!source.includes(expression) || first === undefined) {
			record();
			return true;
		}
		record(text, `"${first.slice(move.root.length)}"`);
		record(
			expression,
			[
				expression,
				...rest.map((name) => `within(type, BASE_PACKAGE + "${name.slice(move.root.length)}")`),
			].join(" || "),
		);
		return true;
	}
	return false;
}

// A prefix used to authorize callers must exclude every incoming branch.
// Refuse a mixed branch instead of dropping a legitimate caller.
function mentorScope(source: string, move: Names, composer: boolean, record: RecordEdit) {
	const base = `${move.root}.mentor`;
	const incoming = new Set<string>();
	for (const [from, to] of move.types) {
		if (within(from, base)) {
			record();
			return true;
		}
		if (within(to, base)) {
			const [branch, child] = to.slice(base.length + 1).split(".");
			if (branch === undefined || child === undefined) {
				record();
				return true;
			}
			incoming.add(branch);
		}
	}
	if (incoming.size === 0) {
		return false;
	}
	const checks = [];
	for (const branch of [...incoming].toSorted()) {
		if ([...move.unchanged].some((type) => within(type, `${base}.${branch}`))) {
			record();
			return true;
		}
		checks.push(
			composer
				? `!(origin.getPackageName() + ".").startsWith(MENTOR + "${branch}.")`
				: `!within(type, BASE_PACKAGE + ".mentor.${branch}")`,
		);
	}
	const from = composer
		? '(origin.getPackageName() + ".").startsWith(prefix)'
		: "within(type, MENTOR)";
	if (!source.includes(from)) {
		record();
		return true;
	}
	const condition = composer
		? `(!prefix.equals(MENTOR) || (${checks.join(" && ")}))`
		: checks.join(" && ");
	record(from, `(${from} && ${condition})`);
	return true;
}

// The same prefix can name classes in different modules. Keep a common
// prefix for the first group and qualify the outliers at their use sites.
function exactNames(
	source: string,
	constant: string,
	move: Names,
	text: string,
	record: RecordEdit,
) {
	const pkg = move.root + text.slice(1, -2);
	if (![...move.types].some(([from, to]) => within(from, pkg) || within(to, pkg))) {
		return false;
	}
	const refs = [...source.matchAll(new RegExp(String.raw`\b${constant} \+ "([\w.]+)"`, "gu"))];
	const sets =
		constant === "DELIVERY" ? [...source.matchAll(/Set\.of\(DELIVERY(?:, MENTOR)?\)/gu)] : [];
	const uses = [...source.matchAll(new RegExp(String.raw`\b${constant}\b`, "gu"))];
	if (uses.length !== 1 + refs.length + sets.length || refs.length === 0) {
		record();
		return true;
	}
	let primary = refs.some((match) => move.unchanged.has(`${pkg}.${match[1] ?? ""}`))
		? pkg
		: undefined;
	for (const match of refs) {
		const suffix = match[1] ?? "";
		const type = `${pkg}.${suffix}`;
		const target = move.types.get(type) ?? (move.unchanged.has(type) ? type : undefined);
		if (target?.endsWith(`.${suffix}`) !== true) {
			record();
			return true;
		}
		const prefix = target.slice(0, -suffix.length - 1);
		primary ??= prefix;
		if (prefix !== primary) {
			record(match[0], `BASE_PACKAGE + "${target.slice(move.root.length)}"`);
		}
	}
	if (primary === undefined) {
		record();
		return true;
	}
	record(text, `"${primary.slice(move.root.length)}."`);
	if (sets.length > 0) {
		const roots = projections(move, pkg, true);
		if (roots?.includes(primary) !== true) {
			record();
			return true;
		}
		const all = [
			constant,
			...roots
				.filter((name) => name !== primary)
				.map((name) => `BASE_PACKAGE + "${name.slice(move.root.length)}."`),
		];
		for (const [set] of sets) {
			record(set, set.replace(constant, all.join(", ")));
		}
	}
	return true;
}
