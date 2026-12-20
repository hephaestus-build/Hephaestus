import {
	architectureLiteral,
	architectureReference,
	changedMatches,
	namesMovedPackage,
	referenceExpression as architectureExpression,
	testFixture,
} from "./architecture.ts";
import { splitInterfaces } from "./interfaces.ts";
import { nestedDescriptor } from "./nested.ts";
import type { Sources } from "./plan.ts";
import { trackedReferences } from "./tracked.ts";

// The proof compares these complete expressions before looking for individual names.
export const referenceExpression = new RegExp(
	architectureExpression.source +
		String.raw`|tool\("\w+"\)|Class\.forName\("[\w.]+" \+ simpleName\)|"[\w.]+#\w+"`,
	"u",
);

export interface Names {
	create?: Map<string, string>;
	root: string;
	paths: Sources;
	types: Sources;
	modules: Sources;
	unchanged: ReadonlySet<string>;
}

// An exact type (including a nested type or enum member) has one destination.
// A package used for a scan or log level covers all its descendants.
function lookup(move: Names) {
	const packages = new Map<string, Set<string>>();
	for (const [from, to] of move.types) {
		let parent = from.slice(0, from.lastIndexOf("."));
		while (parent.length > move.root.length) {
			const targets = packages.get(parent) ?? new Set<string>();
			const tail = from.slice(parent.length);
			targets.add(to.endsWith(tail) ? to.slice(0, -tail.length) : "?");
			packages.set(parent, targets);
			parent = parent.slice(0, parent.lastIndexOf("."));
		}
	}
	for (const type of move.unchanged) {
		let parent = type.slice(0, type.lastIndexOf("."));
		while (parent.length > move.root.length) {
			packages.get(parent)?.add(parent);
			parent = parent.slice(0, parent.lastIndexOf("."));
		}
	}
	return (name: string) => {
		const type = /^(?<name>(?:[a-z]\w*\.)+[A-Z]\w*)/u.exec(name)?.groups?.name;
		if (type !== undefined) {
			const target = move.types.get(type);
			if (target !== undefined) {
				return `${target}${name.slice(type.length)}`;
			}
			const pkg = type.slice(0, type.lastIndexOf("."));
			return !move.unchanged.has(type) && packages.has(pkg) ? "?" : undefined;
		}
		const targets = packages.get(name);
		if (!targets) {
			return;
		}
		const [target] = targets;
		return targets.size === 1 && target !== "?" ? target : "?";
	};
}

export const javaTokens =
	/\/\*[\s\S]*?\*\/|\/\/[^\n]*|'(?:[^'\\\n]|\\.)'|"""(?:[^"\\]|"(?!"")|\\[\s\S])*"""|"(?:[^"\\\n]|\\.)*"/gu;
const className = /\bde\.tum\.cit\.aet\.hephaestus(?:\.[\w$]+)+/gu;

// OpenRewrite can leave package Javadoc unresolved. Only the reference before
// the label is a binding. A split package can also contain types that stay put.
export function javadocLinks(source: string, types: Sources) {
	if (!source.includes("{@link")) {
		return source;
	}
	return source.replaceAll(javaTokens, (token) => {
		if (!token.startsWith("/**")) {
			return token;
		}
		return token.replaceAll(
			/\{@link(?:plain)?\s+(?:\*\s*)?[\w.$]*(?:#[\w$]+(?:\([^)}]*\))?)?/gu,
			(target) =>
				target.replaceAll(/\b(?:[a-z]\w*\.)+[A-Z]\w*/gu, (name) => types.get(name) ?? name),
		);
	});
}

const scans =
	/@(?:[\w.]+\.)?(?:EntityScan|EnableJpaRepositories|ComponentScan|ConfigurationPropertiesScan)\b/u;
const hints =
	/\b(?:RuntimeHints|RegisterReflectionForBinding|TypeReference\.of|Class\.forName|resolveClassName|registerType|registerReflection)\b/u;
const metric =
	/(?:\.(?:tag|tags|counter|timer|gauge|summary|distributionSummary)\s*\(\s*[^)]|(?:Counter|Timer|Gauge|DistributionSummary)\.builder\s*\()/u;
const lock = /@(?:[\w.]+\.)?(?:SchedulerLock|Job)\b|\b(?:lockName|jobName)\b/u;

// These constants are concatenated into JPQL. Do not infer this from a nearby
// @Query: both files also contain SQL or values that are not class references.
function queryFragment(file: string, source: string, context: string, key: string, root: string) {
	const activity =
		file.endsWith("/activity/overview/ActivityQueryRepository.java") &&
		context.endsWith("String EVENT = ") &&
		key === `${root}.activity.ActivityEventType.` &&
		/@Query\([\w +]*\bWORK_PAGE\b[\w +]*\)/u.test(source);
	const audience =
		file.endsWith("/practices/review/TeamAudience.java") &&
		context.endsWith("private static final String TEAM = ") &&
		key === `${root}.practices.spi.ReviewAudience.TEAM`;
	if (!activity && !audience) {
		return false;
	}
	const comparison = activity
		? /" COUNT\(\*\) FILTER \(WHERE grouped\.eventType = " \+ EVENT \+ "[A-Z_]+\) AS \w+,"/gu
		: /" AND team_audience_(?:review|source)\.audience = " \+ TEAM \+ "\){1,2}"/gu;
	const declaration = activity
		? /String WORK_PAGE = [^;]+;/gu
		: /public static final String JPQL_(?:RESULT|FEEDBACK) = [^;]+;/gu;
	const rest = source.replaceAll(declaration, (fragment) => fragment.replaceAll(comparison, ""));
	if (source === rest) {
		return false;
	}
	const code = rest.replaceAll(javaTokens, "");
	const uses = code.match(activity ? /\bEVENT\b/gu : /(?<!\.)\bTEAM\b/gu);
	return uses?.length === 1;
}

function testReference(file: string, source: string, context: string, text: string, name: string) {
	if (text === `"${name}"`) {
		if (
			file.endsWith("/ReviewToDeliveryContractIntegrationTest.java") &&
			context.endsWith("new LogCapture(")
		) {
			return "test logger";
		}
		if (
			file.endsWith("/ComposeRunGateway.java") &&
			context.endsWith("classNamed(") &&
			/private static Class<\?> classNamed\(String name\)\s*\{\s*try\s*\{\s*return Class\.forName\(name\);/u.test(
				source,
			)
		) {
			return "reflection hint";
		}
		if (
			file.endsWith("/RuntimeRoleContextIntegrationTest.java") &&
			/\bLISTENERS = List\.of\(\s*(?:"[\w.]+",\s*)*$/u.test(context) &&
			/for \(String type : LISTENERS\)\s*\{[^;]*ClassUtils\.forName\(type,/u.test(source)
		) {
			return "listener class lookup";
		}

		return null;
	}
	return testSelector(file, source, context, text, name);
}

function testSelector(file: string, source: string, context: string, text: string, name: string) {
	if (
		file.endsWith("/WorkspaceScopedControllerComplianceTest.java") &&
		text === `"${name}#get"` &&
		/WORKSPACE_INDEPENDENT_ANSWERS = Set\.of\(\s*(?:\/\/[^\n]*\n\s*)*$/u.test(context) &&
		source.includes('String handler = type.getName() + "#" + method.getName();')
	) {
		return "controller method";
	}
	if (
		file.endsWith("/agent/practice/live/CriteriaCaseSelection.java") &&
		text === `"${name}#criteriaCases"` &&
		name.endsWith(".agent.practice.live.CriteriaCaseSelection") &&
		context.endsWith("static final String SOURCE = ") &&
		source.includes("static Stream<Arguments> criteriaCases()")
	) {
		return "JUnit method source";
	}
	return null;
}

function literalKind(
	text: string,
	context: string,
	index: number,
	name: string,
	arch: boolean,
	after: string,
) {
	// Native SQL may contain a stored identifier. In JPQL, only an unquoted
	// class constructor or enum reference is a Java symbol.
	const query = /@(?:[\w.]+\.)?(?:NamedQuery|Query)\b/u.test(context);
	if (
		/@(?:[\w.]+\.)?(?:Formula|Sql|NativeQuery|NamedNativeQuery)\b|\bcreateNativeQuery\s*\(|\b(?:jdbc|jdbcTemplate)\s*\./u.test(
			context,
		) ||
		(query && /\bnativeQuery\s*=\s*true\b/u.test(context + after))
	) {
		return null;
	}
	if (arch) {
		return "ArchUnit";
	}
	if (
		lock.test(context) ||
		metric.test(context) ||
		/\b(?:jsonb|put|writeValueAsString)\b/iu.test(context)
	) {
		return null;
	}
	if (scans.test(context)) {
		return "scan";
	}
	if (hints.test(context)) {
		return "reflection hint";
	}
	const prefix = text.slice(0, index);
	if ((prefix.match(/'/gu)?.length ?? 0) % 2 !== 0 || /(?:--[^\n]*|\/\*[^*]*)$/u.test(prefix)) {
		return null;
	}
	if (
		(/\bnew\s*$/iu.test(prefix) &&
			(query || /\bselect\s+(?:distinct\s+)?new\s+$/iu.test(prefix))) ||
		(/\.[A-Z][A-Z_\d]*$/u.test(name) &&
			(query || /\b\w+\.\w+\s*(?:<>|=|(?:NOT\s+)?IN\s*\()/iu.test(context + prefix)))
	) {
		return "JPQL";
	}
	return null;
}

// Accept the dotted key and indented logging trees in Spring and Helm YAML.
// Other settings may be persistent job or serializer identifiers.
function inLogging(source: string, index: number) {
	const lines = source.slice(0, index).split("\n");
	const current = lines.pop() ?? "";
	if (/\blogging\./u.test(current)) {
		return true;
	}
	let indent = current.search(/\S/u);
	if (indent === -1) {
		indent = current.length;
	}
	for (const line of lines.toReversed()) {
		const depth = line.search(/\S/u);
		if (depth === -1 || depth >= indent || line.trimStart().startsWith("#")) {
			continue;
		}
		if (/^\s*logging(?:\.[\w.-]+)?:/u.test(line)) {
			return true;
		}
		indent = depth;
		if (indent === 0) {
			break;
		}
	}
	return false;
}
function isArchitectureTest(file: string, source: string) {
	return (
		file.includes("/architecture/") ||
		/Arch(?:itecture)?Test\.java$/u.test(file) ||
		/\bextends HephaestusArchitectureTest\b/u.test(source)
	);
}

export function externalNames(files: Sources, move: Names) {
	const entries = new Set<string>();
	const blocked = new Set<string>();
	const edits = new Map<string, Map<string, string>>();
	const target = lookup(move);
	let found = 0;
	function reference(surface: string, file: string, name: string, from?: string, to?: string) {
		found += 1;
		const line = `${surface} ${name} in ${file}`;
		entries.add(line);
		if (from === undefined || to === undefined || to.includes("?")) {
			blocked.add(line);
			return;
		}
		if (from === to) {
			return;
		}
		const replacements = edits.get(file) ?? new Map<string, string>();
		replacements.set(from, to);
		edits.set(file, replacements);
	}
	const handled = splitInterfaces(files, move, reference);
	const tracked = trackedReferences(files, move, reference);
	function resource(file: string, source: string) {
		// ServiceLoader looks up the descriptor by binary name. The recipe
		// can edit providers but cannot rename a resource.
		const service = /(?:^|\/)META-INF\/services\/(?<type>[^/]+)$/u.exec(file)?.groups?.type;
		if (service !== undefined && target(service) !== undefined) {
			reference("service descriptor", file, service);
		}
		const config = /\/application[^/]*\.ya?ml$/u.test(file) || file.startsWith("deploy/");
		const hint = /reflect-config|native-image|reachability-metadata/u.test(file);
		const spring =
			/META-INF\/(?:additional-spring-configuration-metadata\.json|spring\.factories|services\/[^/]+|spring\/[^/]+\.imports)$/u.test(
				file,
			);
		for (const match of source.matchAll(className)) {
			const from = match[0];
			const variable = from.indexOf(".$");
			const to = target(variable === -1 ? from : from.slice(0, variable));
			if (
				to === undefined ||
				tracked(file, from, variable === -1 ? to : to + from.slice(variable))
			) {
				continue;
			}
			const logger = config && inLogging(source, match.index);
			let surface = /jsonb/iu.test(source) ? "jsonb literal" : "stored name";
			if (logger) {
				surface = "logger or configuration";
			}
			if (hint) {
				surface = "reflection hint";
			}
			if (spring) {
				surface = "Spring metadata";
			}
			if (logger || hint || spring) {
				reference(surface, file, from, from, to);
			} else {
				reference(surface, file, from);
			}
		}
	}
	function architecturePackage(file: string, source: string, text: string, index: number) {
		const key = text.slice(1, -1);
		// A test can join a bare name to the base package. No edit can tell that
		// name from a table or a topic, so a reviewer must read the list.
		if (/^[a-z]\w*(?:\.[a-z]\w*)*$/u.test(key) && target(`${move.root}.${key}`) !== undefined) {
			reference("bare package name", file, key, text, text);
			return;
		}
		if (
			key === ".integration.identity" &&
			file.endsWith("/EntryPointArchTest.java") &&
			source.slice(0, index).endsWith("ADAPTER.matcher(BASE_PACKAGE + ") &&
			source
				.slice(index + text.length)
				.trimStart()
				.startsWith(").matches())")
		) {
			reference("ArchUnit adapter negative control", file, key, text, text);
			return;
		}
		if (/^\.{1,2}\w/u.test(key)) {
			const short = key.replaceAll(/^\.+|\.+$/gu, "");
			const pkg = `${move.root}.${short}`;
			const to = target(pkg);
			if (to === "?") {
				const edit = architectureReference(file, source, text, index, pkg, move);
				reference("ArchUnit package", file, key, edit?.from, edit?.to);
				return;
			}
			if (to !== undefined) {
				reference(
					"ArchUnit package",
					file,
					key,
					text,
					text.replace(short, to.slice(move.root.length + 1)),
				);
			}
		}
	}
	const packages = new Set<string>();
	for (const type of [...move.types.keys(), ...move.unchanged]) {
		let pkg = type.slice(0, type.lastIndexOf("."));
		while (pkg.length > move.root.length && !packages.has(pkg)) {
			packages.add(pkg);
			pkg = pkg.slice(0, pkg.lastIndexOf("."));
		}
	}
	// The plan cannot correct these patterns, so a reviewer must read them.
	function openPattern(file: string, source: string, text: string, index: number, read: boolean) {
		const key = text.slice(1, -1);
		const planned = edits.get(file);
		const edited = planned?.get(text) ?? text.replace(key, () => planned?.get(key) ?? key);
		const change = changedMatches(move, text, edited, source.slice(0, index));
		if (change === null) {
			const moves = (name: string) => target(name) !== undefined;
			if (!read && namesMovedPackage(move.root, text, (name) => packages.has(name), moves)) {
				entries.add(`unread package pattern ${key} in ${file}`);
			}
			return;
		}
		// An edit of a whole expression can keep the classes that the literal alone loses.
		if (change.gained > 0 || (change.lost > 0 && !read)) {
			const counts = `${String(change.gained)} gained, ${String(change.lost)} lost`;
			entries.add(`package pattern (${counts}) ${key} in ${file}`);
		}
	}
	function java(file: string, source: string) {
		const arch = isArchitectureTest(file, source);
		const info = file.endsWith("/package-info.java");
		let input = source;
		for (const [from, to] of nestedDescriptor(file, source, move.paths) ?? []) {
			reference("Modulith nested contract", file, to || "remove child module", from, to);
			input = input.replace(from, " ".repeat(from.length));
		}
		for (const literal of input.matchAll(javaTokens)) {
			if (!literal[0].startsWith('"')) {
				continue;
			}
			const text = literal[0];
			const key = text.slice(1, -1);
			if (info && handled.get(file)?.has(key) === true) {
				continue;
			}
			const module = move.modules.get(key);
			if (info && module !== undefined) {
				reference("Modulith dependency", file, key, text, `"${module}"`);
			} else if (info && key.includes("::") && move.modules.has(key.split("::")[0] ?? "")) {
				reference("Modulith interface", file, key);
			}
			if (arch && architectureLiteral(file, source, text, literal.index, move, reference)) {
				continue;
			}
			const earlier = found;
			if (arch) {
				architecturePackage(file, source, text, literal.index);
			}
			qualified(file, source, text, literal.index, arch);
			if (arch) {
				openPattern(file, source, text, literal.index, found > earlier);
			}
		}
	}
	// The package splits between the two tools. Pass their full names to the
	// private helper only when we can enumerate every call and resolve its class.
	function tools(file: string, source: string, name: string, index: number) {
		const expression = `Class.forName("${name}." + simpleName)`;
		const helper = "private static Class<?> tool(String simpleName)";
		const callPattern = /(?<![\w$.])tool\("(?<type>\w+)"\)/gu;
		const calls = [...source.matchAll(callPattern)].map((call) => ({
			from: call[0],
			type: `${name}.${call.groups?.type ?? ""}`,
		}));
		const other = source.replace(helper, "").replaceAll(callPattern, "");
		if (
			!source.includes(helper) ||
			!source.startsWith(expression, index - "Class.forName(".length) ||
			calls.length === 0 ||
			/\btool\s*\(|::\s*tool\b/u.test(other.replaceAll(javaTokens, " ")) ||
			source.match(/\bsimpleName\b/gu)?.length !== 2 ||
			other.includes('tool("')
		) {
			reference("unresolved tool lookup", file, name);
			return;
		}
		if (calls.every(({ type }) => move.unchanged.has(type))) {
			reference("tool lookup", file, name, expression, expression);
			return;
		}
		for (const { from, type } of calls) {
			const to = move.types.get(type) ?? (move.unchanged.has(type) ? type : "?");
			reference("reflected tool", file, type, from, `tool("${to}")`);
		}
		reference("tool lookup", file, name, expression, "Class.forName(simpleName)");
	}
	function testLiteral(
		file: string,
		source: string,
		context: string,
		text: string,
		index: number,
		name: string,
		to: string,
	) {
		const key = text.slice(1, -1);
		if (
			file.endsWith("/project/mcp/McpTeamProjectToolIntegrationTest.java") &&
			name === `${move.root}.practices.mcp` &&
			key === `${name}.`
		) {
			tools(file, source, name, index);
			return true;
		}
		const after = source.slice(index + text.length);
		const use =
			move.types.has(name) && /^\s*[),;]/u.test(after)
				? testReference(file, source, context, text, name)
				: null;
		if (use !== null) {
			reference(use, file, name, text, text.replace(name, to));
			return true;
		}
		if (
			file.endsWith("/testconfig/PinnedParksTest.java") &&
			context.trimEnd().endsWith("assertThat(PinnedParks.shortLibraryInitializationWait(") &&
			text === `"Waited for initialization of ${name} by"` &&
			/^\s*\+ " another thread",\s*Duration\.ofMillis\(25\)\)\)\s*\.isFalse\(\)/u.test(after)
		) {
			reference("class initialization fixture", file, name, name, to);
			return true;
		}
		// This row is created by the test from the matching event object.
		// Production publication names still need their own inventory decision.
		if (
			file.endsWith("/notification/RoleChangeEmailIntegrationTest.java") &&
			name === `${move.root}.notification.RoleChangeEmailRequested` &&
			context.trimEnd().endsWith("jdbc.update(") &&
			text.replaceAll(/\s+/gu, " ") ===
				`""" INSERT INTO event_publication(id,publication_date,listener_id,serialized_event,event_type) VALUES (?,now(),'role-notice-test',?,'${name}') """` &&
			/^,\s*entry\.getKey\(\),\s*mapper\.writeValueAsString\(new RoleChangeEmailRequested\(change, entry\.getValue\(\)\)\)\);/u.test(
				after,
			)
		) {
			reference("test publication fixture", file, name, name, to);
			return true;
		}
		if (key === name && testFixture(file, source, index, name, files, move)) {
			reference("test fixture", file, name, text, text);
			return true;
		}
		return false;
	}
	function qualified(file: string, source: string, text: string, index: number, arch: boolean) {
		const key = text.slice(1, -1);
		for (const match of text.matchAll(className)) {
			const name = match[0];
			const to = target(name);
			if (to === undefined) {
				continue;
			}
			const context = source.slice(
				Math.max(source.lastIndexOf(";", index) + 1, index - 500),
				index,
			);
			if (arch && to !== "?" && (key === `${name}.` || key === `${name}..`)) {
				// A bare package prefix would also rewrite imports and class names.
				reference("ArchUnit package", file, name, text, text.replace(name, to));
				continue;
			}
			if (arch && to === "?") {
				const edit = architectureReference(file, source, text, index, name, move);
				reference("ArchUnit", file, name, edit?.from, edit?.to);
				continue;
			}
			if (
				file.includes("/src/main/java/") &&
				queryFragment(file, source, context, key, move.root)
			) {
				reference("JPQL enum", file, name, text, text.replace(name, to));
				continue;
			}
			if (
				file.includes("/src/test/java/") &&
				testLiteral(file, source, context, text, index, name, to)
			) {
				continue;
			}
			const kind = literalKind(
				text,
				context,
				match.index,
				name,
				arch,
				source.slice(index + text.length).split(")", 1)[0] ?? "",
			);
			if (kind === null) {
				reference(
					/jsonb/iu.test(source) ? "jsonb literal" : "stored or configured name",
					file,
					name,
				);
			} else {
				reference(kind, file, name, name, to);
			}
		}
	}
	function dynamic(file: string, source: string) {
		for (const statement of source.split(";")) {
			const tagged = metric.test(statement);
			const scheduled = lock.test(statement);
			if (!tagged && !scheduled) {
				continue;
			}
			const surface = scheduled ? "job or lock" : "metric";
			if (
				/(?:\.class|getClass\(\))\s*\.\s*get(?:Name|CanonicalName|TypeName|PackageName)\s*\(|Class::getName/u.test(
					statement,
				)
			) {
				reference(surface, file, "dynamic class name");
			} else if (statement.includes("getSimpleName()") || scheduled) {
				entries.add(`${surface} stable simple or logical name in ${file}`);
			}
		}
	}
	for (const file of [...files.keys()].toSorted()) {
		const source = files.get(file) ?? "";
		if (file.endsWith(".java")) {
			java(file, source);
			if (file.includes("/src/main/java/")) {
				dynamic(file, source);
			}
		} else {
			resource(file, source);
		}
	}
	return { edits, entries: [...entries].toSorted(), blocked: [...blocked].toSorted() };
}
