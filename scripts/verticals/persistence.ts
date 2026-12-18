import { main, type Move, packageName, root, type Sources, typeName } from "./plan.ts";
import { publications, resolve } from "./publications.ts";
import { javaTokens } from "./references.ts";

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
			// convertValue accepts either a Class or a JavaType from the type
			// factory. Only the input value goes through the serializer.
			const method = calls.at(-1) ?? "";
			const after = code.slice(token.index + token[0].length);
			const lastArgument = /,\s*$/u.test(code.slice(0, token.index)) && /^\s*\)/u.test(after);
			const collection =
				method === "constructCollectionType" &&
				calls.at(-2) === "convertValue" &&
				/^\s*\)\s*\)/u.test(after);
			if (lastArgument && (method === "convertValue" || collection)) {
				continue;
			}
			const writer = calls.some((name) =>
				/^(?:writeValue(?:AsBytes|AsString)?|valueToTree|putPOJO|addPOJO|convertValue)$/u.test(
					name,
				),
			);
			const conversion =
				lastArgument && /^(?:treeToValue|readValue|getObject|queryForObject)$/u.test(method);
			if (writer || (!conversion && calls.some((name) => /^(?:put|set|add)$/u.test(name)))) {
				yield token.groups.type.replaceAll(/\s/gu, "");
			}
		}
	}
}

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
	const registry = publications(files, move);
	for (const entry of registry.entries) {
		entries.add(entry);
	}
	for (const entry of registry.blocked) {
		blocked.add(entry);
	}
	for (const [file, name, count] of registry.fixed) {
		fixedLiteral(file, name, count);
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
	function grantAttribute(code: string) {
		if (
			!code.includes(
				"RequestAttributes attributes = RequestContextHolder.getRequestAttributes();",
			) ||
			!code.includes("attributes.getAttribute(ATTRIBUTE, RequestAttributes.SCOPE_REQUEST)") ||
			code.match(/\bATTRIBUTE\b/gu)?.length !== 2
		) {
			return false;
		}
		let writer = false;
		let reader = false;
		for (const [path, body] of files) {
			if (!path.startsWith(main) || !body.includes("McpCallGrant")) {
				continue;
			}
			const source = body.replaceAll(javaTokens, " ");
			if (/import\s+static\s+[\w.]+\.McpCallGrant\s*\.\s*\*/u.test(source)) {
				return false;
			}
			const uses = source.match(/\bMcpCallGrant\s*\.\s*ATTRIBUTE\b/gu)?.length ?? 0;
			if (uses === 0) {
				continue;
			}
			if (uses !== 1) {
				return false;
			}
			if (
				!writer &&
				(path === `${main}core/auth/mcp/McpGrantGuard.java` ||
					path === `${main}accounts/core/auth/mcp/McpGrantGuard.java`) &&
				/request\.attributes\(\)\s*\.put\(\s*McpCallGrant\.ATTRIBUTE,\s*new McpCallGrant\(/u.test(
					source,
				)
			) {
				writer = true;
			} else if (
				path === `${main}core/mcp/McpWriteScopeFilter.java` &&
				source.includes("request.attribute(McpCallGrant.ATTRIBUTE)")
			) {
				reader = true;
			} else {
				return false;
			}
		}
		return writer && reader;
	}
	function grantKeys(file: string, code: string) {
		const type = typeName(file);
		const grant = `${root}.core.auth.mcp.McpCallGrant`;
		const guard = `${root}.core.auth.mcp.McpGrantGuard`;
		if (
			type !== grant &&
			type !== guard &&
			type !== `${root}.accounts.core.auth.mcp.McpGrantGuard`
		) {
			return;
		}
		const key = type === grant ? grant : `${guard}.challenge`;
		const field =
			type === grant
				? "public static final String ATTRIBUTE"
				: "private static final String CHALLENGE";
		const literal = code.includes(`${field} = "${key}";`);
		if (literal) {
			fixedLiteral(file, key);
			record("MCP request attribute", file, key, false);
			return;
		}
		const declaration = `${field} = `;
		const value =
			type === grant
				? "McpCallGrant.class.getName();"
				: 'McpGrantGuard.class.getName() + ".challenge";';
		const index = code.indexOf(declaration + value);
		const source = code.replaceAll(javaTokens, " ");
		const verified =
			index !== -1 &&
			(type === grant
				? grantAttribute(source)
				: source.includes("request.attribute(CHALLENGE)") &&
					/RequestContextHolder\.currentRequestAttributes\(\)\s*\.setAttribute\(CHALLENGE, refusal, RequestAttributes\.SCOPE_REQUEST\)/u.test(
						source,
					) &&
					source.match(/\bCHALLENGE\b/gu)?.length === 3);
		record("MCP request attribute", file, key, !verified);
		return verified ? index + declaration.length : undefined;
	}
	// The catalog reads the publication discriminator. Prove the exact SQL
	// comparison and its migration pair independently of the JSON predicates.
	function publicationReader(file: string, code: string, index: number, target: string) {
		return (
			file === `${main}activity/adapter/ActivityPersonDataCatalog.java` &&
			target === `${root}.activity.ActivityFact` &&
			/new JdbcPersonDataStore\(\s*jdbc,\s*mapper,\s*"activity_publication",\s*"event_publication",\s*"t\.event_type='" \+ $/u.test(
				code.slice(0, index),
			) &&
			code.slice(index).startsWith(`ActivityFact.class.getName() + "' AND (" + """`) &&
			registry.change !== undefined &&
			registry.changes.includes(`event_type\t${target}\t${move.types.get(target) ?? ""}`)
		);
	}
	function classNames(file: string, code: string) {
		const type = typeName(file);
		const grantKey = grantKeys(file, code);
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
			if (target === type && (name.index === grantKey || requestKey(file, code, name.index))) {
				record("request attribute", file, target, false);
				continue;
			}
			if (publicationReader(file, code, name.index, target)) {
				record("event_publication reader", file, target, false);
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
	return { entries: [...entries].toSorted(), blocked: [...blocked].toSorted(), registry };
}
