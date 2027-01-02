import type { Criterion } from "#src/reviews/workflows/contract/checks.ts";

// More questions in one call give shorter looks at each. Calibration compares the sizes on the same cases.
const together = 5;

/**
 * The method of a Workflow version without code of its own. It is source text, so that it is published, drawn and
 * run like every other method, and an author can start from it.
 */
export function standardMethod(criteria: readonly Criterion[]) {
	const keys = criteria.map(({ key }) => key);
	const calls = [];
	for (let from = 0; from < keys.length; from += together) {
		const bundle = JSON.stringify(keys.slice(from, from + together)).replaceAll(",", ", ");
		calls.push(
			`\tawait kit.check(${bundle}, {\n\t\tlabel: "Answer the criteria",\n\t\tevidence: sources,\n\t\tby: kit.model("judge"),\n\t});`,
		);
	}
	return `import type { Method } from "@hephaestus/workflow";

export default (async (kit) => {
	const sources = await kit.sources();
${calls.join("\n")}
}) satisfies Method;
`;
}
