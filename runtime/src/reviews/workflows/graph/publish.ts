import ts from "@typescript/typescript6";
import { z } from "zod";
import { readSchemas, type ReadName } from "#src/reviews/workflows/contract/work.ts";
import type { Declarations } from "./draft.ts";

import type { WorkflowData } from "#src/reviews/workflows/contract/checks.ts";
import type { Graph, Node, Operation } from "#src/reviews/workflows/contract/graph.ts";
import type { Meta } from "#src/reviews/workflows/contract/kit.ts";

import { itemKinds } from "#src/reviews/workflows/contract/items.ts";

import { readNames } from "#src/context/queries/reads.ts";

const reads = new Set<string>(readNames);
// Ordinary names of variables and methods too, so these count only as `kit.check(...)`.
const ofKit = new Set<string>(["sources", "subjects", "check", "finding"]);
const onKit = (node: ts.Node) =>
	ts.isPropertyAccessExpression(node) && nameOf(node.expression) === "kit";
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
	"sources",
	"subjects",
	"check",
	"finding",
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
		if (key === "kind" || key === "partType" || key === "relation") {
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
		fail(node, "Use find, open, search, follow or history.");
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
	if (ofKit.has(node.text)) {
		if (ts.isBindingElement(parent)) {
			fail(node, `Write kit.${node.text}.`);
		}
		if (!onKit(parent)) {
			return;
		}
	}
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

function property(options: ts.Node | undefined, key: string) {
	if (!options || !ts.isObjectLiteralExpression(options)) {
		return;
	}
	for (const prop of options.properties) {
		if (ts.isPropertyAssignment(prop) && nameOf(prop.name) === key) {
			return unwrap(prop.initializer);
		}
		if (ts.isShorthandPropertyAssignment(prop) && prop.name.text === key) {
			return prop.name;
		}
	}
}
function optionsFor(node: ts.CallExpression, kind: Operation, roles: Meta["roles"], fail: Reject) {
	if (kind !== "step" && kind !== "agent") {
		return {};
	}
	const options = node.arguments[kind === "agent" ? 2 : 1];
	const option = (key: string) => literal(property(options, key));
	const role = option("role");
	if (
		(kind === "agent" && role === undefined) ||
		(role !== undefined && !Object.hasOwn(roles, role))
	) {
		fail(node, "Use a literal role declared in meta.roles.");
	}
	return { label: option("label"), role };
}

const evaluators = { model: "MODEL", rule: "RULE", tool: "TOOL" } as const;
/** The kind of the subjects that a step names, when the source shows where they come from. */
function kindOf(file: ts.SourceFile, subjects: ts.Expression | undefined) {
	let found: string | undefined;
	function visit(node: ts.Node, from?: string) {
		if (ts.isVariableDeclaration(node) && from !== undefined && nameOf(node.name) === from) {
			ts.forEachChild(node, (child) => {
				visit(child);
			});
			return;
		}
		if (from === undefined && ts.isCallExpression(node) && nameOf(node.expression) === "subjects") {
			found ??= literal(node.arguments[0]);
		}
		ts.forEachChild(node, (child) => {
			visit(child, from);
		});
	}
	if (subjects) {
		if (ts.isIdentifier(subjects)) {
			visit(file, subjects.text);
		} else {
			visit(subjects);
		}
	}
	return found;
}
/** Why a step cannot ask the criterion in this way. */
function misuseOf(
	criterion: WorkflowData["criteria"][number],
	step: {
		name: keyof typeof evaluators;
		combine: string | undefined;
		chosen: { kind: string | undefined } | undefined;
	},
) {
	const { subject } = criterion;
	if (criterion.form === "MEASUREMENT" && step.name === "model") {
		return "is a measurement. Use kit.rule or kit.tool.";
	}
	if (step.chosen && step.chosen.kind !== subject) {
		return `is about ${subject === undefined ? "the whole item" : `a ${subject}`}, not about a ${step.chosen.kind ?? "chosen part"}.`;
	}
	const ranked = "expectation" in criterion && criterion.requirement === undefined;
	if (step.combine === "WEAKEST" && !ranked) {
		return "has no weakest answer, because it has no expectation or asks about requirements. Use LAST_STEP.";
	}
}
/** Who answers in a step. */
function evaluatorOf(
	node: ts.CallExpression,
	options: ts.Expression | undefined,
	combine: string | undefined,
	fail: Reject,
): { name: keyof typeof evaluators; role?: string; secondLook: boolean } {
	const by = property(options, "by");
	const name = by && ts.isCallExpression(by) ? nameOf(by.expression) : undefined;
	if (!by || !ts.isCallExpression(by) || (name !== "model" && name !== "rule" && name !== "tool")) {
		return fail(by ?? node, "Say who answers: kit.model, kit.rule or kit.tool.");
	}
	if (name !== "model") {
		return { name, secondLook: false };
	}
	const role = literal(by.arguments[0]);
	if (role === undefined) {
		return fail(by, "Name the model role as a literal.");
	}
	const secondLook = property(by.arguments[1], "secondLook")?.kind === ts.SyntaxKind.TrueKeyword;
	if (secondLook && combine === "WEAKEST") {
		return fail(by, "A second look needs one answer to doubt. Use LAST_STEP.");
	}
	return { name, role, secondLook };
}
function checkStep(
	file: ts.SourceFile,
	node: ts.CallExpression,
	{ criteria }: WorkflowData,
	fail: Reject,
) {
	const [list, options] = node.arguments;
	const label = literal(property(options, "label"));
	if (!list || !ts.isArrayLiteralExpression(list) || list.elements.length === 0) {
		return fail(node, "Name the criteria of a check as literals.");
	}
	if (label === undefined || label.trim() === "") {
		return fail(node, "Give the check a literal label.");
	}
	const subjects = property(options, "subjects");
	const chosen = subjects && { kind: kindOf(file, subjects) };
	const combine = literal(property(options, "combine"));
	const { name, role, secondLook } = evaluatorOf(node, options, combine, fail);
	const keys = list.elements.map((element) => {
		const key = literal(element);
		const criterion = criteria.find((one) => one.key === key);
		if (key === undefined || !criterion) {
			return fail(element, `The Workflow declares no criterion "${key ?? element.getText(file)}".`);
		}
		const misuse = misuseOf(criterion, { name, combine, chosen });
		return misuse === undefined ? key : fail(element, `"${key}" ${misuse}`);
	});
	if (new Set(keys).size < keys.length) {
		return fail(list, "Name each criterion once.");
	}
	return {
		label,
		criteria: keys,
		by: evaluators[name],
		...(role === undefined ? {} : { role }),
		secondLook,
	};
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
	data?: WorkflowData,
) {
	function line(node: ts.Node) {
		return file.getLineAndCharacterOfPosition(node.getStart(file)).line + 1;
	}
	function fail(node: ts.Node, reason: string): never {
		throw new SyntaxError(`${filename}:${line(node)}: ${reason}`);
	}
	const meta: Meta = data
		? {
				name: data.name,
				inputs: data.reads.map((source) =>
					"partType" in source ? source.partType : source.relation,
				),
				roles: {},
			}
		: metadata(file, fail, declarations);
	const answered = new Set<string>();
	// A Workflow with criteria names its roles where it uses them.
	function use(role: string | undefined) {
		if (data && role !== undefined) {
			meta.roles[role] = { kind: "language", required: true };
		}
	}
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
	function distinct(name: string) {
		let id = name;
		for (let n = 2; ids.has(id); n += 1) {
			id = `${name}-${n}`;
		}
		ids.add(id);
		return id;
	}
	function checking(
		node: ts.CallExpression,
		kind: "sources" | "subjects" | "check" | "finding",
	): Node {
		if (!data) {
			return fail(node, "Declare the criteria of the Workflow first.");
		}
		const at = { line: line(node), body: children(node) };
		let result: Node;
		if (kind === "check") {
			const step = checkStep(file, node, data, fail);
			use(step.role);
			for (const key of step.criteria) {
				answered.add(key);
			}
			result = { ...at, ...step, kind, id: distinct(`check-${step.criteria[0] ?? ""}`) };
		} else {
			const of = kind === "subjects" ? literal(node.arguments[0]) : undefined;
			const parts: readonly string[] = itemKinds[data.on.item].parts;
			if (kind === "subjects" && (of === undefined || !parts.includes(of))) {
				return fail(node, `Name one of these parts as a literal: ${parts.join(", ")}.`);
			}
			const name = of === undefined ? kind : `${kind}-${of}`;
			result = { ...at, kind, id: distinct(name), label: of ?? kind };
		}
		sites.set(node, result.id);
		return result;
	}
	function effect(node: ts.CallExpression, kind: Exclude<Operation, "check">): Node {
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
		if (data && kind === "agent") {
			use(literal(property(node.arguments[2], "role")));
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
				(onKit(node.expression) ||
					(!ofKit.has(kind) && (!reads.has(kind) || ts.isIdentifier(node.expression))))
			) {
				return [
					kind === "sources" || kind === "subjects" || kind === "check" || kind === "finding"
						? checking(node, kind)
						: effect(node, kind),
				];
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
	const forgotten = data?.criteria.find(({ key }) => !answered.has(key));
	if (forgotten) {
		fail(file, `No step answers the criterion "${forgotten.key}".`);
	}
	return { graph, nodes: [...ids], roles: Object.keys(meta.roles) };
}

/** Read the same syntax tree that emits the executable. Never import an author's module here. */
export function publish(
	filename: string,
	source: string,
	declarations?: Declarations,
	data?: WorkflowData,
) {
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
					description = describe(file, filename, sites, declarations, data);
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
