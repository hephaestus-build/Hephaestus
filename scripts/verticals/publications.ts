import { parseAllDocuments } from "yaml";

import {
	application,
	placed,
	main,
	type Move,
	packageName,
	root,
	type Sources,
	typeName,
} from "./plan.ts";
import { migration, migrationPath, supportedClass } from "./publication-migration.ts";
import { javaTokens } from "./references.ts";

export function resolve(file: string, source: string, name: string) {
	if (name.startsWith(`${root}.`)) {
		return name;
	}
	const first = name.split(".")[0] ?? "";
	const code = source.replaceAll(javaTokens, " ");
	const imported = [...code.matchAll(/\bimport\s+(?:static\s+)?(?<type>[\w.]+)\s*;/gu)]
		.map((match) => match.groups?.type ?? "")
		.find((type) => type.endsWith(`.${first}`));
	if (imported !== undefined) {
		return `${imported}${name.slice(first.length)}`;
	}
	if (
		new RegExp(String.raw`\b(?:record|class|enum|interface)\s+${RegExp.escape(first)}\b`, "u").test(
			code,
		) &&
		!typeName(file).endsWith(`.${first}`)
	) {
		return `${typeName(file)}.${name}`;
	}
	return `${packageName(file)}.${name}`;
}

// Only the unconditional default from the input tree proves the registry trigger.
// A second spelling or a profile override makes the effective value ambiguous.
export function moduleListenersOnly(files: Sources) {
	const resources = `${application}src/main/resources/`;
	const config = files.get(`${resources}application.yml`);
	if (config === undefined) {
		return false;
	}
	let settings = 0;
	for (const [file, source] of files) {
		if (file.startsWith(resources) && /\/application[^/]*\.(?:ya?ml|properties)$/u.test(file)) {
			settings += source.match(/registry[-_]?trigger[-_]?annotation/giu)?.length ?? 0;
		}
	}
	const docs = parseAllDocuments(config);
	const defaults = docs[0];
	return (
		settings === 1 &&
		docs.every((doc) => doc.errors.length === 0 && doc.warnings.length === 0) &&
		defaults !== undefined &&
		!defaults.hasIn(["spring", "profiles"]) &&
		!/\b(?:on-?profile|on-?cloud-?platform)\b/iu.test(config.slice(0, defaults.range[1])) &&
		defaults.getIn(["spring", "modulith", "events", "registry-trigger-annotation"]) ===
			"org.springframework.modulith.events.ApplicationModuleListener"
	);
}

function outsideRegistry(
	code: string,
	annotation: string,
	attributes: string,
	restricted: boolean,
) {
	if (
		!annotation.startsWith("@TransactionalEventListener") ||
		!/^import org\.springframework\.transaction\.event\.TransactionalEventListener;$/mu.test(code)
	) {
		return;
	}
	// Modulith requires AFTER_COMMIT even when no trigger annotation is configured.
	const phase =
		/^\s*phase\s*=\s*TransactionPhase\.(?<phase>BEFORE_COMMIT|AFTER_COMPLETION|AFTER_ROLLBACK|AFTER_COMMIT)\s*(?:,\s*fallbackExecution\s*=\s*(?:true|false)\s*)?$/u.exec(
			attributes,
		)?.groups?.phase;
	if (
		phase !== undefined &&
		/^import org\.springframework\.transaction\.event\.TransactionPhase;$/mu.test(code)
	) {
		return phase === "AFTER_COMMIT" && !restricted ? undefined : phase;
	}
	return restricted && /^\s*(?:fallbackExecution\s*=\s*(?:true|false)\s*)?$/u.test(attributes)
		? "AFTER_COMMIT"
		: undefined;
}

// A source file can declare several top-level types. Only the type named
// by the path has a proven destination in the class map.
function* scopes(source: string) {
	const scope: string[] = [];
	let pending;
	for (const token of source
		.replaceAll(javaTokens, " ")
		.matchAll(
			/(?<![\w.])(?<kind>record|final\s+class|class|interface|enum)\s+(?<name>[\p{ID_Continue}$]+)|[{}]/gu,
		)) {
		if (token[0] === "{") {
			scope.push(pending?.name ?? "");
			yield { name: scope.join("$"), kind: pending?.kind };
			pending = undefined;
		} else if (token[0] === "}") {
			scope.pop();
			yield { name: scope.join("$"), kind: undefined };
		} else {
			pending = token.groups;
		}
	}
}

function declaresListener(file: string, prefix: string) {
	const enclosing = [...scopes(prefix)].at(-1);
	return enclosing?.name === typeName(file).split(".").at(-1);
}

// Reads the header after a declared or created type up to its body.
// Type arguments, record components and constructor arguments are skipped.
function header(code: string, start: number) {
	let text = "";
	let angles = 0;
	let parens = 0;
	for (let index = start; index < code.length; index += 1) {
		const char = code[index] ?? "";
		if (parens > 0 || char === "(") {
			parens += Number(char === "(") - Number(char === ")");
		} else if (char === "<" || (char === ">" && angles > 0)) {
			angles += char === "<" ? 1 : -1;
		} else if (angles === 0 && /[{};)]/u.test(char)) {
			return char === "{" ? { text, body: index } : null;
		} else if (angles === 0) {
			text += char;
		}
	}
	return null;
}

// Yields each named and anonymous class body with the names of its direct supertypes.
function* declarations(file: string, code: string) {
	const scope: string[] = [];
	let pending: { name: string; body: number } | undefined;
	for (const token of code.matchAll(
		/(?<![\w.$@])(?:(?<kind>class|interface|record|enum)\s+(?<name>[\p{ID_Continue}$]+)|new\s+(?<created>[\p{ID_Continue}$.]+))|[{}]/gu,
	)) {
		if (token[0] === "{") {
			scope.push(pending?.body === token.index ? pending.name : "");
			continue;
		}
		if (token[0] === "}") {
			scope.pop();
			continue;
		}
		const { kind, name = "", created } = token.groups ?? {};
		const found = header(code, token.index + token[0].length);
		if (found === null || (created !== undefined && found.text.trim() !== "")) {
			continue;
		}
		const outer = [packageName(file), ...scope.filter(Boolean)].join(".");
		if (created !== undefined) {
			yield { file, name: `${outer}.new ${created}`, abstract: false, supers: [created] };
			continue;
		}
		pending = { name, body: found.body };
		const modifiers = code.slice(
			Math.max(...[";", "{", "}"].map((end) => code.lastIndexOf(end, token.index))) + 1,
			token.index,
		);
		const clauses = found.text
			.replaceAll(/@[\p{ID_Continue}$.]+/gu, " ")
			.split(/\b(?<keyword>extends|implements|permits)\b/u);
		yield {
			file,
			name: `${outer}.${name}`,
			abstract: kind === "interface" || /\babstract\b/u.test(modifiers),
			supers: clauses.flatMap((clause, index) =>
				clauses[index - 1] === "extends" || clauses[index - 1] === "implements"
					? clause
							.split(",")
							.map((type) => type.trim())
							.filter(Boolean)
					: [],
			),
		};
	}
}

// Spring also finds a listener annotation on an interface method and on an
// overridden or inherited method. The stored ID names the class that declares
// the method that runs. An override or a compiler bridge method changes that
// class, so a listener on a type with a subtype has no provable ID.
function inherited(
	files: Sources,
	definitions: Map<string, string>,
	durable: ReadonlySet<string>,
	listenersOfMovedEvents: ReadonlySet<string>,
	move: Move,
) {
	const blocked: string[] = [];
	const affected = new Set(listenersOfMovedEvents);
	const types = [];
	for (const file of definitions.values()) {
		const source = files.get(file) ?? "";
		const code = source.replaceAll(javaTokens, " ");
		const wildcards = [...code.matchAll(/\bimport\s+(?<scope>[\w.]+)\.\*\s*;/gu)].map(
			(match) => match.groups?.scope ?? "",
		);
		for (const declared of declarations(file, code)) {
			if (move.paths.has(file)) {
				affected.add(declared.name);
			}
			types.push({
				...declared,
				supers: declared.supers.flatMap((name) => [
					resolve(file, code, name),
					...wildcards.map((scope) => `${scope}.${name}`),
				]),
			});
		}
	}
	// A moved override can change the stored ID even when its base and event stay put.
	const parents = new Map(types.map(({ name, supers }) => [name, supers]));
	for (const name of affected) {
		for (const base of parents.get(name) ?? []) {
			affected.add(base);
		}
	}
	const bearing = durable.intersection(affected);
	for (const { name, file, abstract } of types) {
		if (abstract && bearing.has(name)) {
			blocked.push(`event_publication inherited listener on abstract ${name} in ${file}`);
		}
	}
	for (let grown = true; grown;) {
		grown = false;
		for (const { name, supers } of types) {
			if (!bearing.has(name) && supers.some((base) => bearing.has(base))) {
				bearing.add(name);
				grown = true;
			}
		}
	}
	for (const { file, name, supers } of types) {
		const base = supers.find((candidate) => bearing.has(candidate));
		if (base !== undefined) {
			blocked.push(`event_publication inherited listener ${name} from ${base} in ${file}`);
		}
	}
	return blocked;
}

// An explicit ID can predate either move. The outer type moves as one
// file and the nested part of the binary name must match exactly.
export function matchesType(original: string, current: string) {
	if (!supportedClass.test(original)) {
		return false;
	}
	if (original === current) {
		return true;
	}
	const outer = original.split("$")[0] ?? "";
	const home = (type: string) =>
		placed("java", `${type.slice(root.length + 1).replaceAll(".", "/")}.java`);
	const nested = original.slice(outer.length);
	return current.endsWith(nested) && home(outer) === home(current.split("$")[0] ?? "");
}

function pinnedSignature(file: string, stable: string | undefined, method: string, event: string) {
	const signature = /^(?<type>[\w.]+)\.(?<method>\w+)\((?<event>[\w.$]+)\)$/u.exec(
		stable ?? "",
	)?.groups;
	if (
		signature?.method !== method ||
		signature.type === undefined ||
		signature.event === undefined ||
		!matchesType(signature.type, typeName(file)) ||
		!matchesType(signature.event, event)
	) {
		return;
	}
	return { handler: `${signature.type}.${method}`, event: signature.event };
}

export function* listeners(file: string, source: string, restricted = false) {
	if (!source.includes("EventListener") && !source.includes("ApplicationModuleListener")) {
		return;
	}
	const code = source.replaceAll(
		/\/\*[\s\S]*?\*\/|\/\/[^\n]*|"""[\s\S]*?"""|"(?:[^"\\\n]|\\.)*"/gu,
		(token) =>
			token.startsWith('"') && !token.startsWith('"""') ? token : " ".repeat(token.length),
	);
	for (const listener of code.matchAll(
		/@(?:[\w.]+\.)?(?:ApplicationModuleListener|TransactionalEventListener)\b(?:\s*\((?<attributes>(?:[^"()]|"(?:[^"\\]|\\.)*")*)\))?/gu,
	)) {
		const attributes = listener.groups?.attributes ?? "";
		const method =
			/^\s*(?:@[\w.]+(?:\([^)]*\))?\s*)*(?:public |protected |private )?void\s+(?<method>\w+)\s*\(\s*(?<event>[\w.$]+)\s+\w+\s*\)/u.exec(
				code.slice(listener.index + listener[0].length),
			)?.groups;
		const id = /(?:^|,)\s*id\s*=\s*"(?<id>[\w.$(),:-]+)"\s*(?:,|$)/u.exec(attributes);
		const stable = id?.groups?.id;
		if (
			method?.event === undefined ||
			method.method === undefined ||
			!declaresListener(file, code.slice(0, listener.index)) ||
			/\b(?:classes|value)\s*=/u.test(attributes) ||
			(stable === undefined && /\bid\s*=/u.test(attributes))
		) {
			yield null;
			continue;
		}
		// JDBC and Spring use Class.getName(), with a dollar separator for nested events.
		const resolved = resolve(file, code, method.event);
		const event = resolved.replaceAll(/(?<=[A-Z]\w*)\.(?=[A-Z])/gu, "$");
		const phase = outsideRegistry(code, listener[0], attributes, restricted);
		const durable =
			/^@(?:org\.springframework\.modulith\.events\.)?ApplicationModuleListener\b/u.test(
				listener[0],
			);
		const pinned = durable ? pinnedSignature(file, stable, method.method, event) : undefined;
		const index =
			id === null
				? -1
				: listener.index + listener[0].indexOf("(") + 1 + id.index + id[0].indexOf('"');
		yield {
			index,
			pinned,
			event,
			method: method.method,
			stable,
			phase,
			durable: durable && !/\bphase\s*=/u.test(attributes),
		};
	}
}

/** The explicit listener IDs of a source. The registry stores them, so no class name in them follows a move. */
export function listenerIds(file: string, source: string) {
	return new Set([...listeners(file, source)].flatMap((listener) => listener?.stable ?? []));
}

// Modulith stores the runtime class. Only a record or final class proves that
// every publication has the listener parameter's exact binary name.
export function fixedEventType(files: Sources, event: string) {
	const outer = event.split("$")[0] ?? "";
	if (!outer.startsWith(`${root}.`)) {
		return false;
	}
	const file = `${main}${outer.slice(root.length + 1).replaceAll(".", "/")}.java`;
	const source = files.get(file) ?? "";
	const binaryName = event.slice(event.lastIndexOf(".") + 1);
	const kind = scopes(source).find((type) => type.name === binaryName)?.kind;
	return kind === "record" || kind?.startsWith("final") === true;
}

export function publications(files: Sources, move: Move) {
	const restricted = moduleListenersOnly(files);
	const entries: string[] = [];
	const blocked: string[] = [];
	const fixed: [string, string, number][] = [];
	const explicit = new Set<string>();
	const implicit = new Set<string>();
	const pairs = new Map<string, string>();
	const changes = new Set<string>();
	const excluded: string[] = [];
	const durableTypes = new Set<string>();
	const listenersOfMovedEvents = new Set<string>();
	const definitions = new Map(
		[...files.keys()].filter((file) => file.startsWith(main)).map((file) => [typeName(file), file]),
	);

	// Derive the expected identity from the file destinations independently of
	// the class map that supplies the SQL. A missing pair cannot mean "unchanged".
	function target(name: string, surface: string, file: string) {
		const outer = name.split("$")[0] ?? "";
		const declaration = definitions.get(outer);
		const path = declaration === undefined ? undefined : move.paths.get(declaration);
		const expected = path === undefined ? outer : typeName(path);
		const mapped = move.types.get(outer) ?? outer;
		const nested = name.slice(outer.length);
		if (
			declaration === undefined ||
			mapped !== expected ||
			!supportedClass.test(name) ||
			!supportedClass.test(expected + nested)
		) {
			blocked.push(`event_publication.${surface} unpaired ${name} in ${file}`);
		} else if (mapped !== outer) {
			pairs.set(name, mapped + nested);
		}
		return expected + nested;
	}

	function checkExplicit(
		file: string,
		stable: string,
		event: string,
		pinned: ReturnType<typeof pinnedSignature>,
		pins: Map<string, Set<string>>,
		eventMoved: boolean,
	) {
		explicit.add(stable);
		if (pinned !== undefined) {
			const events = pins.get(pinned.handler) ?? new Set<string>();
			events.add(event);
			pins.set(pinned.handler, events);
			if (eventMoved || pinned.event !== event) {
				fixed.push([file, pinned.event, 1]);
			}
		} else if (stable.startsWith(`${root}.`) && stable.includes("(")) {
			blocked.push(`event_publication.listener_id unexpected signature ${stable} in ${file}`);
		}

		for (const key of move.names.edits.get(file)?.keys() ?? []) {
			if (stable.includes(key)) {
				blocked.push(
					`event_publication.listener_id unexpected listener rewrite ${stable} in ${file}`,
				);
			}
		}
	}

	function scan(type: string, file: string) {
		const source = files.get(file) ?? "";
		const pins = new Map<string, Set<string>>();
		for (const listener of listeners(file, source, restricted)) {
			if (!listener) {
				blocked.push(`event_publication unresolved listener ${type} in ${file}`);
				continue;
			}
			const { event, method, stable, phase, durable } = listener;
			const handler = `${type}.${method}`;
			const signature = `${handler}(${event})`;
			const eventMoved = move.types.has(event.split("$")[0] ?? "");
			const affected = move.paths.has(file) || eventMoved;
			if (phase !== undefined) {
				entries.push(`transaction listener outside registry ${phase} ${signature} in ${file}`);
				if (phase === "AFTER_COMMIT" && affected) {
					excluded.push(
						`${signature} outside registry because application.yml selects ApplicationModuleListener`,
					);
				}
				continue;
			}
			const id = stable ?? signature;
			entries.push(
				`event_publication.event_type ${event} in ${file}`,
				`event_publication.listener_id ${id} in ${file}`,
			);
			if (!fixedEventType(files, event)) {
				blocked.push(`event_publication.event_type ${event} in ${file}`);
			}
			if (!durable) {
				if (eventMoved) {
					blocked.push(
						`event_publication.event_type unknown registry trigger for ${event} in ${file}`,
					);
				}
				if (affected) {
					blocked.push(
						`event_publication.listener_id unknown registry trigger for ${signature} in ${file}`,
					);
				}
				continue;
			}
			durableTypes.add(type);
			if (eventMoved) {
				listenersOfMovedEvents.add(type);
			}
			const nextEvent = target(event, "event_type", file);
			const nextId = stable ?? `${target(type, "listener_id", file)}.${method}(${nextEvent})`;
			if (stable === undefined) {
				implicit.add(id);
				implicit.add(nextId);
			} else {
				checkExplicit(file, stable, event, listener.pinned, pins, eventMoved);
			}
			if (event !== nextEvent) {
				changes.add(`event_type\t${event}\t${nextEvent}`);
			}
			if (id !== nextId) {
				changes.add(`listener_id\t${id}\t${nextId}`);
			}
		}
		for (const [handler, events] of pins) {
			fixed.push([file, handler, events.size]);
		}
	}
	for (const [type, file] of definitions) {
		scan(type, file);
	}
	blocked.push(...inherited(files, definitions, durableTypes, listenersOfMovedEvents, move));
	for (const id of explicit) {
		if (implicit.has(id)) {
			blocked.push(`event_publication.listener_id ambiguous explicit ID ${id}`);
		}
	}
	const change = blocked.length === 0 ? migration(pairs, explicit) : undefined;
	if (change) {
		if (files.has(migrationPath(change.file, files.keys()))) {
			blocked.push(`event_publication migration already exists: ${change.file}`);
		}
		for (const row of changes) {
			entries.push(`event_publication covered by the generated rewrite: ${row}`);
		}
	}
	return {
		entries,
		blocked,
		fixed,
		change,
		changes: [...changes].toSorted(),
		excluded: excluded.toSorted(),
	};
}
