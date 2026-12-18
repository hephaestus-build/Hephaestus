import type { Sources } from "./plan.ts";

interface Names {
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

const className = /\bde\.tum\.cit\.aet\.hephaestus(?:\.[\w$]+)+/gu;
const scans =
	/@(?:[\w.]+\.)?(?:EntityScan|EnableJpaRepositories|ComponentScan|ConfigurationPropertiesScan)\b/u;
const hints =
	/\b(?:RuntimeHints|RegisterReflectionForBinding|TypeReference\.of|Class\.forName|resolveClassName|registerType|registerReflection)\b/u;
const metric =
	/(?:\.(?:tag|tags|counter|timer|gauge|summary|distributionSummary)\s*\(\s*[^)]|(?:Counter|Timer|Gauge|DistributionSummary)\.builder\s*\()/u;
const lock = /@(?:[\w.]+\.)?(?:SchedulerLock|Job)\b|\b(?:lockName|jobName)\b/u;

function literalKind(text: string, context: string, index: number, name: string, arch: boolean) {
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
	if (
		!text.includes(`'${name}`) &&
		((/@Query\b/u.test(context) && /\bnew\s*$/iu.test(text.slice(0, index))) ||
			(/\.[A-Z][A-Z_\d]+$/u.test(name) &&
				(/@Query\b/u.test(context) || /\b\w+\.\w+\s*(?:<>|=|IN\s*\()/iu.test(context + text))))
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
export function externalNames(files: Sources, move: Names) {
	const entries = new Set<string>();
	const blocked = new Set<string>();
	const edits = new Map<string, Map<string, string>>();
	const target = lookup(move);
	function reference(surface: string, file: string, name: string, from?: string, to?: string) {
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
	function docs(file: string, source: string) {
		for (const match of source.matchAll(
			/github\.com\/hephaestus-build\/Hephaestus\/(?:tree|blob)\/main\/(?<path>server\/application\/src\/(?:main|test)\/java\/[\w/$.-]+)/gu,
		)) {
			const path = match.groups?.path ?? "";
			const moved = move.paths.get(path);
			if (moved !== undefined) {
				reference("GitHub source link", file, path, match[0], match[0].replace(path, moved));
			} else if (
				[...move.paths.keys()].some((old) => old.startsWith(`${path.replace(/\/$/u, "")}/`))
			) {
				reference("GitHub directory link", file, path);
			}
		}
	}
	function resource(file: string, source: string) {
		const config = /\/application[^/]*\.ya?ml$/u.test(file) || file.startsWith("deploy/");
		const hint = /reflect-config|native-image|reachability-metadata/u.test(file);
		const spring =
			/META-INF\/(?:additional-spring-configuration-metadata\.json|spring\.factories)$/u.test(file);
		for (const match of source.matchAll(className)) {
			const from = match[0];
			const to = target(from);
			if (to === undefined) {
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
	function java(file: string, source: string) {
		const arch = file.includes("/architecture/") || /Arch(?:itecture)?Test\.java$/u.test(file);
		const info = file.endsWith("/package-info.java");

		for (const literal of source.matchAll(/"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"/gu)) {
			const text = literal[0];
			const key = text.slice(1, -1);
			const module = move.modules.get(key);
			if (info && module !== undefined) {
				reference("Modulith dependency", file, key, text, `"${module}"`);
			} else if (info && key.includes("::") && move.modules.has(key.split("::")[0] ?? "")) {
				reference("Modulith interface", file, key);
			}
			if (arch && /^\.{1,2}\w/u.test(key)) {
				const short = key.replaceAll(/^\.+|\.+$/gu, "");
				const to = target(`${move.root}.${short}`);
				if (to !== undefined) {
					reference(
						"ArchUnit package",
						file,
						key,
						text,
						to === "?" ? "?" : text.replace(short, to.slice(move.root.length + 1)),
					);
				}
			}
			for (const match of text.matchAll(className)) {
				const name = match[0];
				const to = target(name);
				if (to === undefined) {
					continue;
				}
				const context = source.slice(
					Math.max(source.lastIndexOf(";", literal.index) + 1, literal.index - 500),
					literal.index,
				);
				const kind = literalKind(text, context, match.index, name, arch);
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
		if (file.startsWith("docs/")) {
			docs(file, source);
		} else if (file.endsWith(".java")) {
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
