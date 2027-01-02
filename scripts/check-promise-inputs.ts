/**
 * Fails when `scripts/promises/` and `server/openapi.yaml` disagree: an input of a workspace route of which
 * `workspace-inputs.ts` does not say what it names, or an address that the API does not have. The promise tests need a
 * running server, so they run late, and a read of a dead address finds nothing there, as if the promise held. This
 * check needs only the API description. docs/contributor/e2e-testing.mdx § Promises says how to add an entry.
 */
import { globSync, readFileSync } from "node:fs";
import path from "node:path";

import { inputsOf, OPERATIONS, type Operation } from "./promises/api-description.ts";
import {
	inAWorkspace,
	KIND_PATTERNS,
	NO_CONTROL,
	unnamedInputs,
} from "./promises/workspace-inputs.ts";

const HERE = "/workspaces/{workspaceSlug}";
const METHOD = "GET|POST|PUT|PATCH|DELETE";
/** The address in a call, after its method. */
const CALL = new RegExp(
	`"(?<method>${METHOD})",\\s*(?:\`(?<template>[^\`]*)\`|"(?<plain>[^"]*)")`,
	"gu",
);
/** `METHOD /route`, and the input that can follow it. A route without its workspace is one below it. */
const NAME = new RegExp(
	`["'\`](?<method>${METHOD}) (?<written>(?:\\$\\{HERE\\})?/[^\\s"'\`]*)(?: (?:(?:path|query|header|body) )?(?<input>[\\w.{}$-]+))?`,
	"gu",
);

/**
 * Whether `written`, with an expression for any part, can be an address of `route`. A word is an id, such as the
 * conversation `main`, only between two steps that the route has too: anywhere else a dead word would pass as one.
 */
function canBe(written: string, route: string): boolean {
	const asked = (written.split("?")[0] ?? "").replaceAll(/\$\{[^{}]*\}/gu, "*").split("/");
	let steps = route.split("/");
	if (asked[0] !== "") {
		// An expression at the start holds any number of steps.
		asked.shift();
		steps = asked.length === 0 ? [] : steps.slice(-asked.length);
	}
	const same = (at: number) => asked[at] !== undefined && asked[at] === steps[at];
	return (
		asked.length === steps.length &&
		asked.every(
			(step, at) =>
				same(at) ||
				step.includes("*") ||
				(steps[at]?.startsWith("{") === true && same(at - 1) && same(at + 1)),
		)
	);
}

/** An expression can hold any name. */
const hasInput = (operation: Operation, name: string) =>
	name.startsWith("${") ||
	[...operation.parameters, ...inputsOf(operation)].some((input) =>
		[input.name, ...input.name.replaceAll("{}", "").split(".")].includes(name),
	);

/** The addresses in the text of a promise test that no operation has. */
export function unknownAddresses(source: string, operations = OPERATIONS): string[] {
	const calls = [...source.matchAll(CALL)].flatMap(({ groups }) => {
		const { method = "", template, plain } = groups ?? {};
		const written = template ?? plain ?? "";
		return operations.some((one) => one.method === method && canBe(written, one.route))
			? []
			: [`${method} ${written}`];
	});
	const names = [...source.matchAll(NAME)].flatMap(({ groups }) => {
		const { method = "", written = "", input } = groups ?? {};
		const route = written.replace(/^\$\{HERE\}/u, HERE);
		const operation = operations.find(
			(one) => one.method === method && [route, HERE + route].includes(one.route),
		);
		return operation && (input === undefined || hasInput(operation, input))
			? []
			: [[method, route, input].filter((part) => part !== undefined).join(" ")];
	});
	return [...calls, ...names];
}

/** Each way to choose one side of every `(?:a|b)`. A group with `$` is an end of the address, not a choice of one. */
function choices(pattern: string): string[] {
	const group = /\(\?:(?<inner>(?:[^()$]|\\.)*)\)(?<optional>\??)/u.exec(pattern);
	if (group === null) {
		return pattern.split(/\|(?![^(]*\))/u);
	}
	const { inner = "", optional } = group.groups ?? {};
	return [...inner.split("|"), ...(optional === "" ? [] : [""])].flatMap((side) =>
		choices(pattern.replace(group[0], () => side)),
	);
}

/** The choices of `patterns` that fit none of `names`. */
export const deadPatterns = (patterns: readonly RegExp[], names: readonly string[]): string[] =>
	patterns.flatMap(({ source }) =>
		[...new Set(choices(source))].filter(
			(choice) => !names.some((name) => new RegExp(choice, "u").test(name)),
		),
	);

/** The stand-ins name the addresses of the providers. */
const PROVIDERS = "stand-in.ts";

function fail(problems: readonly string[], advice: string) {
	if (problems.length > 0) {
		process.stderr.write(`${problems.join("\n")}\n${advice}\n`);
		process.exitCode = 1;
	}
}

if (import.meta.main) {
	fail(
		unnamedInputs(inAWorkspace).map(
			(input) => `${input}: say what it names in scripts/promises/workspace-inputs.ts`,
		),
		"KIND or AT for a record, NAMES_NOTHING for anything else: docs/contributor/e2e-testing.mdx, Promises.",
	);
	const root = path.join(import.meta.dirname, "..");
	const files = globSync("scripts/promises/**/*.ts", { cwd: root });
	const routes = inAWorkspace.map(({ route }) => route.replace(HERE, ""));
	const inputNames = inAWorkspace.flatMap((operation) =>
		inputsOf(operation).map((input) => `${operation.route} ${input.in} ${input.name}`),
	);
	fail(
		[
			...files
				.filter((file) => !file.endsWith(PROVIDERS))
				.flatMap((file) =>
					unknownAddresses(readFileSync(path.join(root, file), "utf8")).map(
						(address) => `${file}: ${address}`,
					),
				),
			...[
				...deadPatterns(KIND_PATTERNS, routes),
				...deadPatterns(Object.values(NO_CONTROL), inputNames),
			].map((pattern) => `scripts/promises/workspace-inputs.ts: ${pattern}`),
		],
		"server/openapi.yaml has no such address or input. Write the new one, or delete the entry.",
	);
	if (process.exitCode === undefined) {
		process.stdout.write(
			"check-promise-inputs: each input of a workspace route says what it names, and the API has each address.\n",
		);
	}
}
