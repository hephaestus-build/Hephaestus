import {
	agent,
	evidence,
	judge,
	pipeline,
	type Practice,
	result,
	work,
	z,
} from "@hephaestus/workflow";

export const meta = {
	name: "Validate and escape untrusted input",
	phases: [{ title: "Trace input" }, { title: "Test each trace" }, { title: "Judge" }],
};

const traceSchema = z.object({
	flows: z.array(
		z.object({
			input: z.string(),
			operation: z.string(),
			evidence: z.array(evidence).min(1),
		}),
	),
});
const verdicts = z.object({
	verdicts: z.array(
		z.object({
			index: z.int().nonnegative(),
			state: z.enum(["protected", "unprotected", "uncertain", "outside scope"]),
			reason: z.string().min(1),
			evidence: z.array(evidence).min(1),
		}),
	),
});

export default async function review({ practice }: { practice: Practice }) {
	const parts = await work.parts({ sources: ["scm.pull-request.diff"] });
	const traces = await pipeline(
		parts,
		async (part) =>
			agent(
				`Trace outside input to operations in the added lines where the input can change what the operation does.\n\n${practice.criteria}`,
				{
					work: part,
					schema: traceSchema,
					phase: "Trace input",
					label: part.title,
				},
			),
		async ({ flows }, part) => {
			if (flows.length === 0) {
				return [];
			}
			const assessment = await agent(
				"Test each trace against the change. Look for an internal value, a safe API, or protection for this exact operation.",
				{
					work: part,
					data: flows,
					schema: verdicts,
					phase: "Test each trace",
					label: part.title,
					check: ({ verdicts: assessments }: z.output<typeof verdicts>) => {
						const seen = new Set(assessments.map(({ index }) => index));
						return seen.size !== assessments.length ||
							seen.size !== flows.length ||
							flows.some((_, index) => !seen.has(index))
							? "Give one assessment for each trace."
							: undefined;
					},
				},
			);
			return assessment.verdicts.map((verdict) => ({
				...verdict,
				flow: flows[verdict.index] ?? null,
			}));
		},
	);
	return agent(
		`${judge(practice)}\nDecide from the traces and their checks. Re-read the change where a trace remains uncertain.`,
		{
			data: traces.flat(),
			schema: result,
			phase: "Judge",
		},
	);
}
