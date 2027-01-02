import { existsSync, readFileSync } from "node:fs";
import path from "node:path";
import { expect, it } from "vitest";

import { ruleTester } from "../rule-tester.ts";
import { noDirectQuoteRead, NOT_YET, QUOTE_READS } from "./no-direct-quote-read.ts";
import { WEBAPP_ROOT } from "./owned-interaction.ts";

const at = (file: string) => path.join(WEBAPP_ROOT, file);
const page = at("src/areas/reviews/checks/history/OwnCheckContainer.tsx");
const [waiting] = Object.keys(NOT_YET);

ruleTester.run("no-direct-quote-read", noDirectQuoteRead, {
	valid: [
		{ filename: page, code: "const read = useEvidenceRead(getOwnCheckOptions({ path }));" },
		{
			filename: page,
			code: "const read = useEvidenceRead({ ...getOwnCheckOptions({ path }), enabled: own });",
		},
		{
			filename: page,
			code: "const reads = useEvidenceReads(ids.map((checkId) => getReviewCheckOptions({ path: { checkId } })));",
		},
		// A key is no read.
		{
			filename: page,
			code: "void queryClient.invalidateQueries({ queryKey: getOwnCheckQueryKey({ path }) });",
		},
		{ filename: page, code: "const list = useQuery(listOwnChecksOptions({ path }));" },
		...(waiting === undefined
			? []
			: [
					{
						filename: at(waiting),
						code: (NOT_YET[waiting] ?? [])
							.map(
								(read, index) => `const read${String(index)} = useQuery(${read}Options({ path }));`,
							)
							.join("\n"),
					},
				]),
	],
	invalid: [
		{
			filename: page,
			code: "const check = useQuery(getOwnCheckOptions({ path }));",
			errors: [{ messageId: "direct", line: 1, column: 24 }],
		},
		{
			filename: page,
			code: "const check = useSuspenseQuery({ ...getReviewCheckOptions({ path }), staleTime: 0 });",
			errors: [{ messageId: "direct" }],
		},
		{
			// Through a name, which a later `useQuery` can take.
			filename: page,
			code: "const options = getReviewAnswersOptions({ path });\nconst answers = useEvidenceRead(options);",
			errors: [{ messageId: "direct", line: 1 }],
		},
		{
			filename: page,
			code: "const checks = useQueries({ queries: ids.map((checkId) => getOwnCheckOptions({ path: { checkId } })) });",
			errors: [{ messageId: "direct" }],
		},
		{
			filename: page,
			code: "await queryClient.fetchQuery(getEvidenceOptions({ path }));",
			errors: [{ messageId: "direct" }],
		},
		{
			// The call itself, in a query function of its own.
			filename: page,
			code: "const { data } = await getStep({ path, throwOnError: true });",
			errors: [{ messageId: "direct" }],
		},
		{
			// The hook as the callee of the read is no argument of it.
			filename: page,
			code: "const read = getOwnCheckOptions(useEvidenceRead)({ path });",
			errors: [{ messageId: "direct" }],
		},
		...(waiting === undefined
			? []
			: [
					{
						filename: at(waiting),
						code: "const read = useEvidenceRead(getOwnCheckOptions({ path }));",
						errors: (NOT_YET[waiting] ?? []).map(() => ({ messageId: "converted" })),
					},
				]),
	],
});

const generated = (file: string) => readFileSync(at(`src/api/${file}`), "utf8");

/** The operations whose answer has a `quote`, through any type that the answer names. */
function readsWithAQuote() {
	const types = new Map(
		generated("types.gen.ts")
			.split(/^export type /mu)
			.slice(1)
			.map((block): [string, string] => {
				const name = /^\w+/u.exec(block)?.[0] ?? "";
				return [name, block.slice(name.length)];
			}),
	);
	const quoting = new Set(
		[...types].filter(([, body]) => /^\s*quote\??:/mu.test(body)).map(([name]) => name),
	);
	let grew = true;
	while (grew) {
		grew = false;
		for (const [name, body] of types) {
			if (
				!quoting.has(name) &&
				(body.match(/\b[A-Z]\w+/gu) ?? []).some((type) => quoting.has(type))
			) {
				quoting.add(name);
				grew = true;
			}
		}
	}
	const queries = generated("@tanstack/react-query.gen.ts");
	return [...quoting]
		.filter((name) => name.endsWith("Responses"))
		.map((name) => name.charAt(0).toLowerCase() + name.slice(1, -"Responses".length))
		.filter((read) => new RegExp(String.raw`\b${read}Options\b`, "u").test(queries));
}

it("names each read whose answer the generated types give a quote", () => {
	const reads = readsWithAQuote();
	expect(reads).toContain("getOwnCheck");
	expect(reads.filter((read) => !QUOTE_READS.includes(read))).toStrictEqual([]);
});

it("waits only for files that exist", () => {
	expect(Object.keys(NOT_YET).filter((file) => !existsSync(at(file)))).toStrictEqual([]);
});
