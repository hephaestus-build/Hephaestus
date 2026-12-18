import { parseAllDocuments } from "yaml";
import {
	application,
	classify,
	destination,
	main,
	type Move,
	packageName,
	root,
	type Sources,
	typeName,
} from "./plan.ts";
import { javaTokens } from "./references.ts";

function resolve(file: string, source: string, name: string) {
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

// On a later plan the handler has already moved. Its stored ID still names
// the original class. Accept that class only at its mapped Java destination.
function pinnedHandler(file: string, stable: string | undefined, method: string, event: string) {
	const suffix = `.${method}(${event})`;
	if (stable === undefined || !stable.startsWith(`${root}.`) || !stable.endsWith(suffix)) {
		return;
	}
	const original = stable.slice(0, -suffix.length);
	if (original !== typeName(file)) {
		if (!/^(?:[a-z]\w*\.)+[A-Z]\w*$/u.test(original)) {
			return;
		}
		const path = `${original.slice(root.length + 1).replaceAll(".", "/")}.java`;
		const owner = classify("java", path);
		if (!owner.startsWith("owner:") || main + destination(owner.slice(6), path) !== file) {
			return;
		}
	}
	return `${original}.${method}`;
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
		if (
			method?.event === undefined ||
			method.method === undefined ||
			/\b(?:classes|value)\s*=/u.test(attributes)
		) {
			yield null;
			continue;
		}
		// JDBC and Spring use Class.getName(), with a dollar separator for nested events.
		const resolved = resolve(file, code, method.event);
		const outer = resolved
			.split(/\.(?=[A-Z])/u)
			.slice(0, 2)
			.join(".");
		const event = outer + resolved.slice(outer.length).replaceAll(".", "$");
		const signature = `${typeName(file)}.${method.method}(${event})`;
		const id = /(?:^|,)\s*id\s*=\s*"(?<id>[^"\\]+)"\s*(?:,|$)/u.exec(attributes);
		const stable = id?.groups?.id;
		const pinned = listener[0].startsWith("@ApplicationModuleListener")
			? pinnedHandler(file, stable, method.method, event)
			: undefined;
		const index =
			id === null
				? -1
				: listener.index + listener[0].indexOf("(") + 1 + id.index + id[0].indexOf('"');
		const phase = outsideRegistry(code, listener[0], attributes, restricted);
		yield { signature, event, outer, stable, pinned, index, phase };
	}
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
	const scope: string[] = [];
	let pending = "";
	for (const token of source
		.replaceAll(javaTokens, " ")
		.matchAll(
			/(?<![\w.])(?<kind>record|final\s+class|class|interface|enum)\s+(?<name>\w+)|[{}]/gu,
		)) {
		if (token[0] === "{") {
			scope.push(pending);
			pending = "";
		} else if (token[0] === "}") {
			scope.pop();
		} else {
			pending = token.groups?.name ?? "";
			if ([...scope, pending].join("$") === binaryName) {
				return token.groups?.kind === "record" || token.groups?.kind?.startsWith("final") === true;
			}
		}
	}
	return false;
}

// Balance calls after masking Java literals and comments. A nested factory can
// put a Class anywhere in the object graph that Jackson writes.
function* serializedClasses(source: string) {
	const code = source.replaceAll(javaTokens, " ");
	if (!/\.\s*class\b/u.test(code)) {
		return;
	}
	const calls: string[] = [];
	for (const token of code.matchAll(
		/(?:(?<method>\b\w+)\s*)?\(|\)|(?<type>\b[\w$]+(?:\s*\.\s*[\w$]+)*?)(?:\s*\[\s*\])*\s*\.\s*class\b/gu,
	)) {
		if (token[0] === ")") {
			calls.pop();
		} else if (token.groups?.type === undefined) {
			calls.push(token.groups?.method ?? "");
		} else {
			const writer = calls.some((name) =>
				/^(?:writeValue(?:AsBytes|AsString)?|valueToTree|putPOJO)$/u.test(name),
			);
			// A conversion's last argument specifies its result type. Only the
			// converted object enters the collection.
			const conversion =
				/^(?:convertValue|treeToValue|readValue|getObject|queryForObject)$/u.test(
					calls.at(-1) ?? "",
				) &&
				/,\s*$/u.test(code.slice(0, token.index)) &&
				/^\s*\)/u.test(code.slice(token.index + token[0].length));
			if (writer || (!conversion && calls.some((name) => /^(?:put|set|add)$/u.test(name)))) {
				yield token.groups.type.replaceAll(/\s/gu, "");
			}
		}
	}
}

// event_type and listener_id are independent. Changing a listener can strand
// the old row even when the event lives in an entirely different module.
export function inventory(files: Sources, move: Move) {
	const entries = new Set(move.names.entries);
	const blocked = new Set(move.names.blocked);
	const definitions = new Set(
		[...files.keys()].filter((file) => file.startsWith(main)).map(typeName),
	);
	function record(surface: string, file: string, name: string, risk: boolean) {
		const line = `${surface} ${name} in ${file}`;
		entries.add(line);
		if (risk) {
			blocked.add(line);
		}
	}
	function moved(name: string) {
		let type = name.replaceAll("$", ".");
		while (type.startsWith(`${root}.`)) {
			if (move.types.has(type)) {
				return true;
			}
			type = type.slice(0, type.lastIndexOf("."));
		}
		return false;
	}
	// The literal scan groups uses by name and file. Each overload must prove a
	// distinct original signature. A second sink cannot borrow its exemption.
	function fixedLiteral(file: string, name: string, count = 1) {
		const source = files.get(file) ?? "";
		if (source.split(name).length !== count + 1) {
			record("stored or configured name", file, name, true);
			return;
		}
		blocked.delete(`stored or configured name ${name} in ${file}`);
	}
	const restricted = moduleListenersOnly(files);
	function publications(file: string, source: string) {
		const pins = new Map<string, Set<string>>();
		for (const listener of listeners(file, source, restricted)) {
			if (!listener) {
				record("event_publication unresolved listener", file, typeName(file), true);
				continue;
			}
			const { signature, event, stable, pinned, phase } = listener;
			if (phase !== undefined) {
				record("transaction listener outside registry", file, `${phase} ${signature}`, false);
				continue;
			}
			record(
				"event_publication.event_type",
				file,
				event,
				moved(event) || !fixedEventType(files, event),
			);
			if (
				stable !== undefined &&
				[...(move.names.edits.get(file)?.keys() ?? [])].some((from) => stable.includes(from))
			) {
				record("event_publication listener rewrite", file, stable, true);
			}
			if (pinned !== undefined) {
				const events = pins.get(pinned) ?? new Set<string>();
				events.add(event);
				pins.set(pinned, events);
			}
			record(
				"event_publication.listener_id",
				file,
				stable ?? signature,
				stable === undefined
					? move.paths.has(file) || moved(event)
					: stable.startsWith(`${root}.`) && stable.includes("(") && pinned === undefined,
			);
		}
		for (const [handler, events] of pins) {
			fixedLiteral(file, handler, events.size);
		}
	}
	function serializers(file: string, code: string) {
		const type = typeName(file);
		for (const annotation of code.matchAll(
			/@(?:[\w.]+\.)?JsonTypeInfo\b(?:\s*\((?<attributes>[^)]*)\))?/gu,
		)) {
			const id =
				/\buse\s*=\s*(?:[\w.]+\.)?(?<id>\w+)/u.exec(annotation.groups?.attributes ?? "")?.groups
					?.id ?? "unknown";
			// A polymorphic base can live outside the move. Class ids and custom resolvers
			// require a new inventory decision before any of their subtypes may move.
			record(
				"Jackson type id",
				file,
				id,
				!["NAME", "NONE", "DEDUCTION", "SIMPLE_NAME"].includes(id),
			);
		}
		if (
			/\b(?:activateDefaultTyping\w*|enableDefaultTyping\w*|setDefaultTyping|JsonTypeIdResolver|JsonTypeResolver|JsonTypeId)\b/u.test(
				code,
			)
		) {
			record("Jackson dynamic type id", file, type, true);
		}
		if (/@(?:[\w.]+\.)?(?:JsonTypeName|JsonSubTypes)\b/u.test(code)) {
			record("Jackson logical name", file, type, false);
		}
		if (/@Scheduled\b/u.test(code)) {
			record("scheduled method", file, type, false);
		}
		if (
			/\b(?:JobBuilder|JobDetail|JobRunr|JobStore|jobClassName|jobClass|QuartzJobBean|org\.quartz|implements\s+Job|job_class_name|job_class)\b/u.test(
				code,
			)
		) {
			record("job class", file, type, true);
		}
	}
	// Both ends of these attributes live in the same request. Check each use
	// of the key so a second sink cannot inherit the request's lifetime.
	function requestKey(file: string, code: string, index: number) {
		const before = code.slice(0, index);
		const after = code.slice(index);
		if (
			file === `${main}practices/review/TeamContentReader.java` &&
			before.endsWith("String key = ") &&
			after.startsWith(
				'TeamContentReader.class.getName() + "." + workspaceId + "." + reader.orElseThrow();',
			)
		) {
			return (
				before.includes("var request = RequestContextHolder.getRequestAttributes();") &&
				after.includes("request.getAttribute(key, RequestAttributes.SCOPE_REQUEST)") &&
				after.includes("request.setAttribute(key, content, RequestAttributes.SCOPE_REQUEST)") &&
				code.match(/\bkey\b/gu)?.length === 3
			);
		}
		if (
			file !== `${main}agent/proxy/ModelEgressConfig.java` ||
			!before.endsWith("static final String PROXY_CALL = ") ||
			!after.startsWith('ModelEgressConfig.class.getName() + ".proxyCall";') ||
			!after.includes("request.attribute(PROXY_CALL).orElse(null) == PROXY_MARK")
		) {
			return false;
		}
		return proxyAttributes(file);
	}
	function proxyAttributes(file: string) {
		const writer = `${main}agent/proxy/LlmProxyService.java`;
		if (
			!(files.get(writer) ?? "").includes(
				".attribute(ModelEgressConfig.PROXY_CALL, ModelEgressConfig.PROXY_MARK)",
			)
		) {
			return false;
		}
		const expected = new Map([
			[file, 2],
			[writer, 1],
		]);
		for (const [path, body] of files) {
			if (!path.startsWith(main) || !body.includes("PROXY_CALL")) {
				continue;
			}
			const uses = body.match(/\bPROXY_CALL\b/gu)?.length ?? 0;
			if (uses !== (expected.get(path) ?? 0)) {
				return false;
			}
		}
		return true;
	}
	function grantKeys(file: string, code: string) {
		const type = typeName(file);
		// The grant and challenge share their original request keys across the package split.
		if (
			(type === `${root}.core.auth.mcp.McpCallGrant` &&
				code.includes(`public static final String ATTRIBUTE = "${type}";`)) ||
			(type === `${root}.core.auth.mcp.McpGrantGuard` &&
				code.includes(`private static final String CHALLENGE = "${type}.challenge";`))
		) {
			const key = type.endsWith(".McpCallGrant") ? type : `${type}.challenge`;
			record("MCP request attribute", file, key, false);
			fixedLiteral(file, key);
		}
	}
	function classNames(file: string, code: string) {
		const type = typeName(file);
		grantKeys(file, code);
		const json =
			/\b(?:jsonb|SqlTypes\.JSON|JsonType|ObjectNode|putObject|putArray|writeValueAsString|writeValueAsBytes)\b/iu.test(
				code,
			);
		if (json) {
			record("jsonb or JSON writer", file, type, false);
		}
		for (const name of code.matchAll(
			/(?<type>[\w.$]+)\.class\s*\.\s*get(?:CanonicalName|Name|TypeName)\s*\(/gu,
		)) {
			const target = resolve(file, code, name.groups?.type ?? "");
			if (target === type && requestKey(file, code, name.index)) {
				record("request attribute", file, target, false);
				continue;
			}
			record(json ? "jsonb class name" : "class name", file, target, moved(target));
		}
		if (!json && !(code.includes("JsonNode") && /\.(?:put|set)\(/u.test(code))) {
			return;
		}
		// A writer can serialize an object from a different owner. Resolve class
		// literals at the use site and reject unknown runtime ids across the tree.
		for (const statement of code.split(";")) {
			if (
				/(?:\.getClass\s*\(\s*\)\s*\.\s*get(?:Name|CanonicalName|TypeName)\s*\(|Class::getName|\bClass<[^>]+>\s+\w+\s*$)/u.test(
					statement,
				)
			) {
				const diagnostic =
					/\.addKeyValue\("error.type",|\blog\.(?:warn|debug|info|error|atError|atWarn|atDebug|atInfo)\s*\(/u.test(
						statement,
					);
				// PreparationFailure.exceptionTypes records the cause chain for
				// ReviewJobTelemetry. Its JSON diagnosis contains only reason codes.
				const causeChain =
					file.endsWith("/agent/job/PreparationFailure.java") &&
					statement.trim() ===
						"current = current.getCause()) types.add(current.getClass().getName())" &&
					!/\.(?:put|set)\w*\([^;]*exceptionTypes/u.test(code);
				record("jsonb dynamic class name", file, type, !diagnostic && !causeChain);
			}
		}
	}
	function customChanges(file: string, source: string) {
		if (file.includes("/db/changelog/")) {
			for (const change of source.matchAll(
				/<customChange\b[^>]*\bclass\s*=\s*["'](?<type>[\w.$]+)["']/gu,
			)) {
				const type = change.groups?.type ?? "";
				if (type.startsWith(`${root}.`)) {
					record("Liquibase custom change", file, type, moved(type) || !definitions.has(type));
				}
			}
		}
	}
	for (const [file, source] of files) {
		const java = file.startsWith(main);
		if (!java && !file.includes("/src/main/resources/")) {
			continue;
		}

		if (
			/\b(?:event_publication|EventPublicationStore|EventPublicationRepository)\b/u.test(source)
		) {
			record("event_publication storage", file, "registry", false);
		}
		if (!java) {
			customChanges(file, source);
			if (/\b(?:job_class_name|job_class|jobClassName|QRTZ_JOB_DETAILS)\b/iu.test(source)) {
				record("job class storage", file, "unknown", true);
			}
			if (/\bjsonb\b/iu.test(source)) {
				record("jsonb schema", file, "column or write", false);
			}
			continue;
		}
		const code = source.replaceAll(/\/\*[\s\S]*?\*\//gu, "");
		publications(file, source);
		serializers(file, code);
		classNames(file, code);
		for (const name of serializedClasses(source)) {
			const target = resolve(file, source, name);
			const unresolved =
				target === `${packageName(file)}.${name}` &&
				!definitions.has(`${packageName(file)}.${name.split(".")[0] ?? ""}`) &&
				/\bimport\s+(?:static\s+)?[\w.]+\.\*\s*;/u.test(source);
			record("serialized class literal", file, target, moved(target) || unresolved);
		}
	}
	return { entries: [...entries].toSorted(), blocked: [...blocked].toSorted() };
}
