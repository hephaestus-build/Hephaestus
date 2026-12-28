import {
	agent,
	batches,
	evidence,
	judge,
	log,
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
const NOTES = z.object({ notes: z.array(z.object({ evidence, says: z.string().max(400) })) });
const CHOICE = z.object({ keep: z.array(z.int()) });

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
	let notes = read.flatMap((answer) => answer.notes);
	const choose = `Name every note that can matter for the practice, for or against, alone or together with a note that you do not see. Leave out only what says the same as another or nothing about it.\n${practice.text}`;
	const beside = { prompt: choose, schema: CHOICE };
	for (let groups = batches(notes, beside); groups.length > 1; groups = batches(notes, beside)) {
		const kept = await parallel(
			groups.map(
				(group) => async () =>
					agent(choose, {
						data: group.map((note, number) => ({ number, ...note })),
						schema: CHOICE,
						phase: "Read",
						check: (answer) =>
							answer.keep.some((number) => group[number] === undefined)
								? `Use the numbers 0 to ${group.length - 1}.`
								: undefined,
					}),
			),
		);
		const next = groups.flatMap((group, index) =>
			group.filter((_, number) => kept[index]?.keep.includes(number) === true),
		);
		log(`${next.length} of ${notes.length} notes go on`);
		if (next.length === notes.length) {
			break;
		}
		notes = next;
	}
	return agent(
		`${judge(practice)}\nThe data are notes from all ${parts.length} parts. Look at a place again when it decides.`,
		{ data: notes, schema: result, phase: "Judge" },
	);
}
