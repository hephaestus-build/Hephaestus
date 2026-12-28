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
	phases: [{ title: "Read", detail: "For work in several parts" }, { title: "Judge" }],
};

const notesSchema = z.object({
	notes: z.array(z.object({ says: z.string(), evidence })).max(20),
});

export default async function judgePractice({ practice }: { practice: Practice }): Promise<Result> {
	const parts = await work.parts();
	if (parts.length <= 1) {
		return agent(judge(practice), { work: parts, schema: result, phase: "Judge" });
	}
	const notes = await parallel(
		parts.map(
			(part) => async () =>
				agent(
					`Note each place that helps decide this practice, for and against. Do not decide the outcome.\n\n${judge(practice)}`,
					{ work: part, schema: notesSchema, phase: "Read", label: part.title },
				),
		),
	);
	return agent(
		`${judge(practice)}\n\nThe data hold notes from all ${parts.length} parts. Read a place again when it decides the outcome.`,
		{ data: z.json().parse(notes), schema: result, phase: "Judge" },
	);
}
