import { $, type ExpressionTransformer, type IR } from "@hey-api/openapi-ts";
import { SyntaxKind } from "typescript";

type ResolveSchema = (reference: string) => IR.SchemaObject;
type Expression = ReturnType<typeof $ | typeof $.attr>;

/** The literals that a property can hold: a const, or the consts of an enum. */
function literalsOf(property: IR.SchemaObject): string[] {
	const values =
		property.const === undefined
			? (property.items ?? []).map((item) => item.const)
			: [property.const];
	return values.length > 0 && values.every((value) => typeof value === "string") ? values : [];
}

function literalProperties(
	schema: IR.SchemaObject,
	resolve: ResolveSchema,
	seen = new Set<string>(),
): Map<string, string[]> {
	if (schema.$ref !== undefined) {
		if (seen.has(schema.$ref)) {
			return new Map();
		}
		return literalProperties(resolve(schema.$ref), resolve, new Set([...seen, schema.$ref]));
	}
	const literals = new Map<string, string[]>();
	for (const [name, property] of Object.entries(schema.properties ?? {})) {
		const values = literalsOf(property);
		if (values.length > 0) {
			literals.set(name, values);
		}
	}
	if (schema.logicalOperator === "and") {
		for (const part of schema.items ?? []) {
			for (const [name, values] of literalProperties(part, resolve, seen)) {
				literals.set(name, values);
			}
		}
	}
	return literals;
}

interface Alternative {
	part: IR.SchemaObject;
	literals: Map<string, string[]>;
}

/**
 * The field whose literals select exactly one alternative. The parser can split the union from
 * its discriminator metadata. The concrete records still declare their literal field, which
 * selects the same exact alternative. One record can serve several literals, but no literal can
 * select two records.
 */
function discriminatorOf(alternatives: Alternative[]): string | undefined {
	return [...(alternatives[0]?.literals.keys() ?? [])].find((name) => {
		const values = alternatives.flatMap((alternative) => alternative.literals.get(name) ?? []);
		return (
			alternatives.every((alternative) => alternative.literals.has(name)) &&
			new Set(values).size === values.length
		);
	});
}

function alternativesOf(parts: readonly IR.SchemaObject[], resolve: ResolveSchema): Alternative[] {
	return parts.map((part) => ({ part, literals: literalProperties(part, resolve) }));
}

function selectedLiterals(alternative: Alternative, discriminator: string): string[] {
	const selected = alternative.literals.get(discriminator);
	if (selected === undefined) {
		throw new Error("A union alternative lost its discriminator literal");
	}
	return selected;
}

/** A step into a property, into each array entry (`*`), or into one alternative of a union. */
type Step = string | { field: string } | { discriminator: string; literals: string[] };

function datePaths(
	schema: IR.SchemaObject,
	resolve: ResolveSchema,
	path: Step[] = [],
	seen = new Set<string>(),
): Step[][] {
	if (schema.$ref !== undefined) {
		if (seen.has(schema.$ref)) {
			return [];
		}
		return datePaths(resolve(schema.$ref), resolve, path, new Set([...seen, schema.$ref]));
	}
	if (schema.type === "string" && (schema.format === "date" || schema.format === "date-time")) {
		return [path];
	}
	if (schema.type === "array") {
		return (schema.items ?? []).flatMap((item) => datePaths(item, resolve, [...path, "*"], seen));
	}
	const properties = Object.entries(schema.properties ?? {}).flatMap(([name, property]) =>
		datePaths(property, resolve, [...path, name], seen),
	);
	const parts = schema.items ?? [];
	const alternatives = schema.logicalOperator === "and" ? [] : alternativesOf(parts, resolve);
	const discriminator = discriminatorOf(alternatives);
	if (discriminator === undefined) {
		// Public response codes are open. Narrow the union by the property the branch owns.
		return [
			...properties,
			...parts.flatMap((item) =>
				datePaths(item, resolve, [], seen).map((suffix): Step[] => {
					const [field] = suffix;
					return alternatives.length > 1 && typeof field === "string" && field !== "*"
						? [...path, { field }, ...suffix]
						: [...path, ...suffix];
				}),
			),
		];
	}
	// A date field of one alternative is absent from its siblings, so the type of the union has
	// no such field. The conversion narrows the value to that alternative first.
	return [
		...properties,
		...alternatives.flatMap((alternative) =>
			datePaths(
				alternative.part,
				resolve,
				[...path, { discriminator, literals: selectedLiterals(alternative, discriminator) }],
				seen,
			),
		),
	];
}

function selects(value: Expression, discriminator: string, literals: string[]) {
	const [first, ...others] = literals.map((literal) =>
		$.binary($(value).attr(discriminator), "===", $.literal(literal)),
	);
	if (first === undefined) {
		throw new Error("A union alternative lost its discriminator literal");
	}
	let condition = first;
	for (const other of others) {
		condition = $.binary(condition, "||", other);
	}
	return condition;
}

function dateAssignment(path: Step[], value: Expression, depth = 0): ReturnType<typeof $.if> {
	const [step, ...rest] = path;
	if (step === undefined) {
		return $.if(value).do($(value).assign($.new("Date").arg(value)));
	}
	if (typeof step === "object") {
		if ("field" in step) {
			return $.if(value).do(
				$.if($.binary($.literal(step.field), SyntaxKind.InKeyword, value)).do(
					dateAssignment(rest, value, depth),
				),
			);
		}
		return $.if(value).do(
			$.if(selects(value, step.discriminator, step.literals)).do(
				dateAssignment(rest, value, depth),
			),
		);
	}
	if (step === "*") {
		const entry = `entry${depth}`;
		return $.if(value).do(
			$.for($.const(entry))
				.of(value)
				.do(dateAssignment(rest, $(entry), depth + 1)),
		);
	}
	const field = $(value).attr(step);
	return $.if(value).do(dateAssignment(rest, field, depth + 1));
}

// The generator delegates unresolved OR unions to this public expression hook.
export const discriminatedUnionDates: ExpressionTransformer = ({
	schema,
	plugin,
	dataExpression,
}) => {
	if (
		dataExpression === undefined ||
		schema.items === undefined ||
		schema.logicalOperator === "and"
	) {
		return;
	}
	const resolve: ResolveSchema = (reference) =>
		plugin.context.resolveIrRef<IR.SchemaObject>(reference);
	const alternatives = alternativesOf(schema.items, resolve);
	const discriminator = discriminatorOf(alternatives);
	if (discriminator === undefined) {
		return;
	}
	const branches = alternatives.flatMap((alternative) => {
		const paths = new Map<string, Step[]>();
		for (const path of datePaths(alternative.part, resolve)) {
			paths.set(JSON.stringify(path), path);
		}
		if (paths.size === 0) {
			return [];
		}
		return selectedLiterals(alternative, discriminator).map((literal) =>
			$.if($.binary($("value").attr(discriminator), "===", $.literal(literal))).do(
				...[...paths.values()].map((path) => dateAssignment(path, $("value"))),
			),
		);
	});
	if (branches.length === 0) {
		return;
	}
	const types = plugin.getPluginOrThrow("@hey-api/typescript");
	const transform = $.func()
		.param("value", (parameter) => {
			parameter.type($.type.or(types.api.schemaToType(types, schema)));
		})
		.do(...branches, $.return("value"));
	const converted = $(transform).call(dataExpression);
	return typeof dataExpression === "string"
		? [$.return(converted)]
		: [$(dataExpression).assign(converted)];
};
