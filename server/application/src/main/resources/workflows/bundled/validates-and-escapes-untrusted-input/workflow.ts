import {
	agent,
	decideEach,
	evidence,
	pipeline,
	type Practice,
	problem,
	type Result,
	work,
	z,
} from "@hephaestus/workflow";

export const meta = {
	name: "Validate and escape untrusted input",
	phases: [{ title: "Find" }, { title: "Refute" }],
};

const flows = z.object({ flows: z.array(problem) });
const verdict = z.discriminatedUnion("says", [
	z.object({
		says: z.enum(["SAFE", "NO_FLOW"]),
		why: z.string().min(1),
		evidence: z.array(evidence).min(1),
	}),
	z.object({ says: z.enum(["HOLDS", "UNSURE"]), why: z.string().min(1) }),
]);

export default async function review({ practice }: { practice: Practice }): Promise<Result> {
	const parts = await work.parts({ sources: ["scm.pull-request.diff"] });
	const passes = await pipeline(
		parts,
		async (part) =>
			agent(
				`Trace outside input to operations in the added lines where that input can change what the operation does.\n\n${practice.text}`,
				{
					work: part,
					schema: flows,
					phase: "Find",
					label: part.title,
					check: (answer) => {
						const old = answer.flows.flatMap((flow, index) =>
							flow.evidence.some((place) => place.added) ? [] : [index + 1],
						);
						return old.length > 0
							? `Flow ${old.join(", ")} quotes no added line. Quote it too, or leave the flow out.`
							: undefined;
					},
				},
			),
		async (answer, part) =>
			decideEach(
				`Try to refute each trace. SAFE means outside input reaches the operation with protection for that operation. NO_FLOW means the value is internal or does not reach it.\n\n${practice.text}`,
				// Optional fields in a problem are omitted when it is sent as data.
				answer.flows.map(({ why, missing, ...flow }) => ({
					...flow,
					...(why === undefined ? {} : { why }),
					...(missing === undefined ? {} : { missing }),
				})),
				{ work: part, schema: verdict, phase: "Refute", label: part.title },
			),
	);
	const checked = passes.flat();
	const holds = checked.filter((finding) => finding.verdict.says === "HOLDS");
	const open = checked.filter((finding) => finding.verdict.says === "UNSURE");
	if (holds.length > 0) {
		const stillOpen =
			open.length > 0 ? ` Another ${open.length.toString()} could not be settled.` : "";
		return {
			reason: `${holds.length.toString()} of ${checked.length.toString()} traces show unprotected input.${stillOpen}`,
			outcome: "NOT_MET",
			problems: holds.map(({ item }) => item),
		};
	}
	if (open.length > 0) {
		return {
			reason:
				"The change leaves questions about where some values come from or how it protects them.",
			outcome: "COULD_NOT_DETERMINE",
			open: open.map(({ item, verdict: assessment }) => ({
				question: `Does the change protect this value? ${item.what}`,
				settledBy: assessment.why,
			})),
		};
	}
	const safe = checked.flatMap(({ verdict: assessment }) =>
		assessment.says === "SAFE" ? assessment.evidence : [],
	);
	return safe.length > 0
		? {
				reason: "The change protects each value from outside before it reaches the operation.",
				outcome: "MET",
				evidence: safe,
			}
		: {
				reason: "No added line lets outside input reach such an operation.",
				outcome: "DOES_NOT_APPLY",
			};
}
