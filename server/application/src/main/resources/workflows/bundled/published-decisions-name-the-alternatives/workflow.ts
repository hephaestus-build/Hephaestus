import {
	agent,
	evidence,
	judge,
	parallel,
	perPerson,
	reviewCheck,
	work,
	z,
	type Workflow,
} from "@hephaestus/workflow";

export const meta = {
	name: "Say what else you considered",
	phases: [{ title: "Read the document" }, { title: "Check the alternatives" }],
};

const body = (place: { path: string }) => place.path.endsWith("/document.md");

export default (async ({ practices }) => {
	const parts = await work.parts();
	const separate = parts.length > 1 ? parts : [];
	const notes = await parallel(
		separate.map(
			(part) => async () =>
				agent(
					"Quote the purpose, decision, options, constraints and reasons. Include reasons apart from their options. Decide nothing.",
					{
						work: part,
						label: part.title,
						phase: "Read the document",
						schema: z.object({ passages: z.array(evidence) }),
					},
				),
		),
	);
	if (notes.includes(null)) {
		throw new Error("Could not read the whole document for alternatives.");
	}
	return perPerson(practices, async (practice, person) =>
		agent(
			`${judge(practice, person)}\nMatch each reason to its option across sections. Cite the body for the decision, options and reasons.`,
			{
				work: parts.length <= 1 ? parts : undefined,
				data: parts.length <= 1 ? undefined : notes,
				phase: "Check the alternatives",
				schema: reviewCheck,
				check(answer) {
					if (answer.outcome === "MET" && answer.evidence?.some(body) !== true) {
						return "Quote the alternative and its reason or the constraint in the document body.";
					}
					return answer.outcome === "NOT_MET" &&
						answer.findings.some((finding) => !finding.evidence.some(body))
						? "Quote the decision in the document body for each finding."
						: undefined;
				},
			},
		),
	);
}) satisfies Workflow;
