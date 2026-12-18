import { main, type Move, packageName, root, type Sources, typeName } from "./plan.ts";

function resolve(file: string, source: string, name: string) {
	if (name.startsWith(`${root}.`)) {
		return name;
	}
	const first = name.split(".")[0] ?? "";
	const imported = [...source.matchAll(/^import (?<type>[\w.]+);/gmu)]
		.map((match) => match.groups?.type ?? "")
		.find((type) => type.endsWith(`.${first}`));
	if (imported !== undefined) {
		return `${imported}${name.slice(first.length)}`;
	}
	if (
		new RegExp(String.raw`\b(?:record|class|enum|interface) ${first}\b`, "u").test(source) &&
		!typeName(file).endsWith(`.${first}`)
	) {
		return `${typeName(file)}.${name}`;
	}
	return `${packageName(file)}.${name}`;
}

function transactionPhase(attributes: string) {
	return /^\s*phase\s*=\s*TransactionPhase\.(?<phase>BEFORE_COMMIT|AFTER_COMPLETION|AFTER_ROLLBACK)\s*(?:,\s*fallbackExecution\s*=\s*(?:true|false)\s*)?$/u.exec(
		attributes,
	)?.groups?.phase;
}

function outsideRegistry(code: string, annotation: string, attributes: string) {
	// Modulith's EventListenerMethodMetadata registers only AFTER_COMMIT.
	// Require the Spring imports and a complete, literal phase declaration.
	const phase = transactionPhase(attributes);
	return phase !== undefined &&
		annotation.startsWith("@TransactionalEventListener") &&
		/^import org\.springframework\.transaction\.event\.TransactionalEventListener;$/mu.test(code) &&
		/^import org\.springframework\.transaction\.event\.TransactionPhase;$/mu.test(code)
		? phase
		: undefined;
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
	// The literal scan groups uses by name and file. Only resolve a unique occurrence:
	// a second use of the same name could be a stored value with a different contract.
	function fixedLiteral(file: string, name: string) {
		const source = files.get(file) ?? "";
		if (source.includes(name) && source.indexOf(name) === source.lastIndexOf(name)) {
			blocked.delete(`stored or configured name ${name} in ${file}`);
		}
	}
	function publications(file: string, code: string) {
		const type = typeName(file);
		for (const listener of code.matchAll(
			/@(?:[\w.]+\.)?(?:ApplicationModuleListener|TransactionalEventListener)\b(?:\s*\((?<attributes>(?:[^"()]|"(?:[^"\\]|\\.)*")*)\))?/gu,
		)) {
			const attributes = listener.groups?.attributes ?? "";
			const method =
				/^\s*(?:@[\w.]+(?:\([^)]*\))?\s*)*(?:public |protected |private )?void\s+(?<method>\w+)\s*\(\s*(?<event>[\w.$]+)\s+\w+\s*\)/u.exec(
					code.slice(listener.index + listener[0].length),
				);
			if (method?.groups?.event === undefined || /\b(?:classes|value)\s*=/u.test(attributes)) {
				record("event_publication unresolved listener", file, type, true);
				continue;
			}
			// Both JDBC and Spring's default listener ID use Class.getName(), including
			// the dollar separator for an event declared inside another class.
			const resolved = resolve(file, code, method.groups.event);
			const outer = resolved
				.split(/\.(?=[A-Z])/u)
				.slice(0, 2)
				.join(".");
			const event = outer + resolved.slice(outer.length).replaceAll(".", "$");
			const handler = `${type}.${method.groups.method ?? "unknown"}`;
			const signature = `${handler}(${event})`;
			const phase = outsideRegistry(code, listener[0], attributes);
			if (phase !== undefined) {
				record("transaction listener outside registry", file, `${phase} ${signature}`, false);
				continue;
			}
			record("event_publication.event_type", file, event, moved(event) || !definitions.has(outer));
			const stable = /(?:^|,)\s*id\s*=\s*"(?<id>[^"\\]+)"\s*(?:,|$)/u.exec(attributes)?.groups?.id;
			if (stable === signature) {
				fixedLiteral(file, handler);
			}
			record(
				"event_publication.listener_id",
				file,
				stable ?? signature,
				stable === undefined && (move.paths.has(file) || moved(event)),
			);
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
		for (const match of code.matchAll(
			/\b(?:put|set|add|writeValueAsBytes|writeValueAsString|valueToTree|putPOJO)\s*\([^;()]*?\b(?<type>[\w.$]+)\.class\s*\)/gu,
		)) {
			const target = resolve(file, code, match.groups?.type ?? "");
			record("serialized class literal", file, target, moved(target));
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
		publications(file, code);
		serializers(file, code);
		classNames(file, code);
	}
	return { entries: [...entries].toSorted(), blocked: [...blocked].toSorted() };
}
