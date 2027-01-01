import ts from "@typescript/typescript6";
import { z } from "zod";
import { readSchemas, type ReadName } from "#src/reviews/workflows/contract/work.ts";
import type { Declarations } from "./draft.ts";

import type { Graph, Node, Operation } from "#src/reviews/workflows/contract/graph.ts";
import type { Meta } from "#src/reviews/workflows/contract/kit.ts";

import { readNames } from "#src/context/queries/reads.ts";

const reads = new Set<string>(readNames);
const operations = new Set<string>([
	"step",
	...readNames,
	"agent",
	"each",
	"parallel",
	"pipeline",
	"child",
	"log",
	"waitFor",
] satisfies Operation[]);

function isOperation(name: string): name is Operation {
	return operations.has(name);
}

function unwrap(expression: ts.Expression) {
	let node = expression;
	while (
		ts.isAsExpression(node) ||
		ts.isSatisfiesExpression(node) ||
		ts.isParenthesizedExpression(node)
	) {
		node = node.expression;
	}
	return node;
}

function literal(node: ts.Node | undefined) {
	return node && ts.isStringLiteralLike(node) ? node.text : undefined;
}

function nameOf(node: ts.Node) {
	if (ts.isIdentifier(node)) {
		return node.text;
	}
	if (ts.isPropertyAccessExpression(node)) {
		return node.name.text;
	}
	return literal(node);
}

type Reject = (node: ts.Node, reason: string) => never;

function allowed(
	node: ts.Node,
	name: string,
	choices: readonly string[] | undefined,
	fail: Reject,
) {
	if (choices && !choices.includes(name)) {
		fail(
			node,
			choices.length > 0
				? `Unknown name "${name}". Choose from ${choices.join(", ")}.`
				: `No choice is available for "${name}".`,
		);
	}
}

const shape = z.object({
	properties: z.record(z.string(), z.unknown()),
	required: z.array(z.string()),
});
function checkRead(
	call: ts.CallExpression,
	kind: ReadName,
	fail: Reject,
	declarations?: Declarations,
) {
	const arg = call.arguments[0];
	if (!arg || call.arguments.length !== 1) {
		return fail(call, "Pass one object to a work read.");
	}
	const value = unwrap(arg);
	if (!ts.isObjectLiteralExpression(value)) {
		return;
	}
	const { properties, required } = shape.parse(readSchemas[kind]);
	const supplied = new Set<string>();
	let dynamic = false;
	for (const prop of value.properties) {
		if (ts.isSpreadAssignment(prop) || ts.isComputedPropertyName(prop.name)) {
			dynamic = true;
			continue;
		}
		const key = nameOf(prop.name);
		if (key === undefined || !Object.hasOwn(properties, key) || supplied.has(key)) {
			return fail(
				prop,
				`Use each ${kind} field once. Choose from ${Object.keys(properties).join(", ")}.`,
			);
		}
		supplied.add(key);
		if (!ts.isPropertyAssignment(prop)) {
			continue;
		}
		const name = literal(unwrap(prop.initializer));
		if (name === undefined) {
			continue;
		}
		if (key === "kind" || key === "part" || key === "relation") {
			allowed(prop.initializer, name, declarations?.[`${key}s`], fail);
		}
	}
	if (!dynamic) {
		for (const key of required) {
			if (!supplied.has(key)) {
				fail(value, `Supply ${key} for ${kind}.`);
			}
		}
	}
}
function metadata(file: ts.SourceFile, fail: Reject, declarations?: Declarations): Meta {
	function fields(value: ts.Expression | undefined) {
		if (!value || !ts.isObjectLiteralExpression(value)) {
			return fail(value ?? file, "Declare metadata with an object literal.");
		}
		const result = new Map<string, ts.Expression>();
		for (const prop of value.properties) {
			if (!ts.isPropertyAssignment(prop)) {
				return fail(prop, "Declare metadata fields by name.");
			}
			const key = nameOf(prop.name);
			if (key === undefined || key.trim() === "" || result.has(key)) {
				return fail(prop, "Give each field a distinct literal name.");
			}
			result.set(key, unwrap(prop.initializer));
		}
		return result;
	}
	const values = file.statements
		.filter(ts.isVariableStatement)
		.filter(
			(stmt) =>
				stmt.modifiers?.some((m) => m.kind === ts.SyntaxKind.ExportKeyword) === true &&
				stmt.declarationList.getFirstToken(file)?.kind === ts.SyntaxKind.ConstKeyword,
		)
		.flatMap((stmt) => [...stmt.declarationList.declarations])
		.filter((decl) => ts.isIdentifier(decl.name) && decl.name.text === "meta");
	const definition = values[0]?.initializer;
	if (values.length !== 1 || !definition) {
		return fail(file, "Export one const meta.");
	}
	const meta = fields(unwrap(definition));
	const name = literal(meta.get("name"));
	const inputs = meta.get("inputs");
	if (name === undefined || name.trim() === "" || !inputs || !ts.isArrayLiteralExpression(inputs)) {
		return fail(definition, "Declare the workflow name and inputs as literals.");
	}
	const roles = [...fields(meta.get("roles"))].map(([key, value]) => {
		allowed(value, key, declarations?.roles, fail);
		const role = fields(value);
		const kind = literal(role.get("kind"));
		const required = role.get("required")?.kind;
		if (
			kind !== "language" &&
			kind !== "decision" &&
			kind !== "embedding" &&
			kind !== "reranking"
		) {
			return fail(value, "Unknown model role kind.");
		}
		if (required !== ts.SyntaxKind.TrueKeyword && required !== ts.SyntaxKind.FalseKeyword) {
			return fail(value, "Specify whether the role is required.");
		}
		return [key, { kind, required: required === ts.SyntaxKind.TrueKeyword }] as const;
	});
	return {
		name,
		inputs: inputs.elements.map((item) => {
			const input = literal(item);
			if (input === undefined || input.trim() === "") {
				return fail(item, "Use a literal input name.");
			}
			allowed(item, input, declarations?.inputs, fail);
			return input;
		}),
		roles: Object.fromEntries(roles),
	};
}

function checkImport(node: ts.Node, fail: Reject) {
	if (
		(ts.isImportDeclaration(node) &&
			node.importClause?.phaseModifier !== ts.SyntaxKind.TypeKeyword) ||
		ts.isImportEqualsDeclaration(node) ||
		(ts.isExportDeclaration(node) && node.moduleSpecifier) ||
		node.kind === ts.SyntaxKind.ImportKeyword
	) {
		fail(node, "Only type imports are available in a workflow.");
	}
}
function checkReference(node: ts.Node, fail: Reject) {
	checkImport(node, fail);
	checkAccess(node, fail);
	checkCall(node, fail);
}
function checkAccess(node: ts.Node, fail: Reject) {
	if (
		ts.isPropertyAccessExpression(node) &&
		nameOf(node.expression) === "kit" &&
		node.name.text === "read"
	) {
		fail(node, "Use find, open, search or follow.");
	}
	if (
		ts.isBindingElement(node) &&
		node.propertyName &&
		(ts.isComputedPropertyName(node.propertyName) || isOperation(nameOf(node.propertyName) ?? ""))
	) {
		fail(node, "Use the original operation name.");
	}
	if (
		ts.isElementAccessExpression(node) &&
		(isOperation(literal(node.argumentExpression) ?? "") || nameOf(node.expression) === "kit")
	) {
		fail(node, "Call the operation by name.");
	}
}
function checkCall(node: ts.Node, fail: Reject) {
	if (!ts.isIdentifier(node) || !isOperation(node.text)) {
		return;
	}
	const { parent } = node;
	if (
		reads.has(node.text) &&
		ts.isPropertyAccessExpression(parent) &&
		nameOf(parent.expression) !== "kit"
	) {
		return;
	}

	if (ts.isBindingElement(parent) || (ts.isPropertyAssignment(parent) && parent.name === node)) {
		return;
	}
	const reference = ts.isPropertyAccessExpression(parent) && parent.name === node ? parent : node;
	if (!ts.isCallExpression(reference.parent) || reference.parent.expression !== reference) {
		fail(node, "Call the operation directly.");
	}
}

function optionsFor(node: ts.CallExpression, kind: Operation, roles: Meta["roles"], fail: Reject) {
	if (kind !== "step" && kind !== "agent") {
		return {};
	}
	const options = node.arguments[kind === "agent" ? 2 : 1];
	function option(key: string) {
		if (!options || !ts.isObjectLiteralExpression(options)) {
			return;
		}
		for (const prop of options.properties) {
			if (ts.isPropertyAssignment(prop) && nameOf(prop.name) === key) {
				return literal(prop.initializer);
			}
		}
	}
	const role = option("role");
	if (
		(kind === "agent" && role === undefined) ||
		(role !== undefined && !Object.hasOwn(roles, role))
	) {
		fail(node, "Use a literal role declared in meta.roles.");
	}
	return { label: option("label"), role };
}

function isDefaultFunction(node: ts.Node) {
	return (
		ts.isFunctionDeclaration(node) &&
		node.modifiers?.some((m) => m.kind === ts.SyntaxKind.DefaultKeyword) === true
	);
}

function describe(
	file: ts.SourceFile,
	filename: string,
	sites: Map<ts.CallExpression, string>,
	declarations?: Declarations,
) {
	function line(node: ts.Node) {
		return file.getLineAndCharacterOfPosition(node.getStart(file)).line + 1;
	}
	function fail(node: ts.Node, reason: string): never {
		throw new SyntaxError(`${filename}:${line(node)}: ${reason}`);
	}
	const meta = metadata(file, fail, declarations);
	const entries = file.statements.filter(
		(s) => isDefaultFunction(s) || (ts.isExportAssignment(s) && s.isExportEquals !== true),
	);
	if (entries.length !== 1) {
		fail(file, "Export one default workflow.");
	}
	const ids = new Set<string>();
	function children(node: ts.Node) {
		const result: Node[] = [];
		ts.forEachChild(node, (child) => {
			result.push(...visit(child));
		});
		return result;
	}
	function effect(node: ts.CallExpression, kind: Operation): Node {
		const reading = readNames.find((name) => name === kind);
		if (reading !== undefined) {
			checkRead(node, reading, fail, declarations);
		}
		const id =
			reading === undefined ? literal(node.arguments[0]) : `${kind}-${node.getStart(file)}`;
		if (id === undefined || id.trim() === "") {
			fail(node, "Give the call a nonempty literal name.");
		}
		if (ids.has(id)) {
			fail(node, "Each call needs a distinct name.");
		}
		ids.add(id);
		if (reading !== undefined) {
			sites.set(node, id);
		}
		const { label, role } = optionsFor(node, kind, meta.roles, fail);
		return {
			kind,
			id,
			label: label ?? id,
			...(role === undefined ? {} : { role }),
			line: line(node),
			body: children(node),
		};
	}
	function branch(node: ts.IfStatement | ts.ConditionalExpression) {
		const result = visit(ts.isIfStatement(node) ? node.expression : node.condition);
		const body = visit(ts.isIfStatement(node) ? node.thenStatement : node.whenTrue);
		const other = ts.isIfStatement(node) ? node.elseStatement : node.whenFalse;
		const otherwise = other ? visit(other) : [];
		if (body.length > 0 || otherwise.length > 0) {
			result.push({
				kind: "branch",
				line: line(node),
				label: "Decided while running",
				body,
				otherwise,
			});
		}
		return result;
	}
	function visit(node: ts.Node): Node[] {
		if (ts.isTypeNode(node)) {
			return [];
		}
		checkReference(node, fail);
		if (ts.isCallExpression(node)) {
			const kind = nameOf(node.expression) ?? "";
			if (
				isOperation(kind) &&
				(!reads.has(kind) ||
					ts.isIdentifier(node.expression) ||
					(ts.isPropertyAccessExpression(node.expression) &&
						nameOf(node.expression.expression) === "kit"))
			) {
				return [effect(node, kind)];
			}
		}
		if (ts.isIfStatement(node) || ts.isConditionalExpression(node)) {
			return branch(node);
		}
		const body = children(node);
		if (body.length === 0) {
			return body;
		}
		if (ts.isIterationStatement(node, false)) {
			return [{ kind: "loop", line: line(node), label: "Iterations decided while running", body }];
		}
		if (ts.isFunctionDeclaration(node) && node.name && !isDefaultFunction(node)) {
			return [{ kind: "helper", line: line(node), label: node.name.text, body }];
		}
		return body;
	}
	const graph: Omit<Graph, "version"> = { ...meta, sequence: visit(file) };
	return { graph, nodes: [...ids], roles: Object.keys(meta.roles) };
}

/** Read the same syntax tree that emits the executable. Never import an author's module here. */
export function publish(filename: string, source: string, declarations?: Declarations) {
	let description: ReturnType<typeof describe> | undefined;
	const output = ts.transpileModule(source, {
		fileName: filename,
		reportDiagnostics: true,
		compilerOptions: {
			target: ts.ScriptTarget.ES2023,
			module: ts.ModuleKind.ESNext,
			newLine: ts.NewLineKind.LineFeed,
		},
		transformers: {
			before: [
				(context) => (file) => {
					const sites = new Map<ts.CallExpression, string>();
					description = describe(file, filename, sites, declarations);
					const visit: ts.Visitor = (node) => {
						if (ts.isCallExpression(node)) {
							const site = sites.get(node);
							if (site !== undefined) {
								const call = ts.visitEachChild(node, visit, context);
								return context.factory.updateCallExpression(
									call,
									call.expression,
									call.typeArguments,
									[...call.arguments, context.factory.createStringLiteral(site)],
								);
							}
						}
						return ts.visitEachChild(node, visit, context);
					};
					return ts.visitEachChild(file, visit, context);
				},
			],
		},
	});
	const error = output.diagnostics?.find((d) => d.category === ts.DiagnosticCategory.Error);
	if (error) {
		const at = error.file?.getLineAndCharacterOfPosition(error.start ?? 0).line ?? 0;
		throw new SyntaxError(
			`${filename}:${at + 1}: ${ts.flattenDiagnosticMessageText(error.messageText, " ")}`,
		);
	}
	if (!description) {
		throw new SyntaxError(`${filename}:1: Missing workflow source.`);
	}
	return { ...description, source: output.outputText };
}
