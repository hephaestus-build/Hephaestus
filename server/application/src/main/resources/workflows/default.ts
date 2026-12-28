import {
	agent,
	evidence,
	judge,
	parallel,
	result,
	work,
	z,
	type Practice,
	type Result,
} from "@hephaestus/workflow";

export const meta = {
	name: "Default",
	phases: [{ title: "Read", detail: "Only for large work" }, { title: "Judge" }],
};
const NOTES = z.object({ notes: z.array(z.object({ evidence, says: z.string() })) });

export default async function judgePractice({ practice }: { practice: Practice }): Promise<Result> {
	const parts = await work.parts();
	if (parts.length === 1) {
		return agent(judge(practice), { work: parts, schema: result, phase: "Judge" });
	}
	const read = await parallel(
		parts.map(
			(part) => async () =>
				agent(
					`Note every place that decides the practice below, for and against. Decide nothing.\n${practice.text}`,
					{ work: part, schema: NOTES, phase: "Read", label: part.title },
				),
		),
	);
	return agent(
		`${judge(practice)}\nThe data are notes from all ${parts.length} parts. Look at a place again when it decides.`,
		{ data: read.flatMap((answer) => answer.notes), schema: result, phase: "Judge" },
	);
}
