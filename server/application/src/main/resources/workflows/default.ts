import {
	agent,
	batches,
	evidence,
	judge,
	log,
	parallel,
	perPerson,
	reviewCheck,
	work,
	z,
	type AgentOptions,
	type Practice,
	type Workflow,
} from "@hephaestus/workflow";

export const meta = {
	name: "Default",
	phases: [{ title: "Read", detail: "Only for large work" }, { title: "Judge" }],
};
const NOTES = z.object({ notes: z.array(z.object({ evidence, says: z.string().max(400) })) });
const CHOICE = z.object({ keep: z.array(z.int()) });

async function judgeEach(
	practice: Practice,
	prompt: string,
	options: Pick<AgentOptions, "work" | "data">,
) {
	return perPerson([practice], async (_, person) =>
		agent(`${judge(practice, person)}${prompt}`, {
			...options,
			schema: reviewCheck,
			phase: "Judge",
			label: person === null ? practice.name : `${practice.name}: ${person.name}`,
		}),
	);
}

async function check(practice: Practice) {
	const parts = await work.parts();
	if (parts.length <= 1) {
		return judgeEach(practice, "", { work: parts });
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
	let notes = read.flatMap((answer) => answer?.notes ?? []);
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
		// A group whose agent failed goes on whole: nobody decided that its notes do not matter.
		const next = groups.flatMap((group, index) => {
			const choice = kept[index];
			return choice ? group.filter((_, number) => choice.keep.includes(number)) : group;
		});
		const failed = kept.filter((choice) => choice === null).length;
		log(
			`${next.length} of ${notes.length} notes go on${
				failed === 0
					? ""
					: `. The agent of ${failed} of ${groups.length} groups failed, so all their notes stay`
			}`,
		);
		if (next.length === notes.length) {
			break;
		}
		notes = next;
	}
	const unread = parts.filter((_, index) => read[index] === null).map(({ title }) => title);
	return judgeEach(
		practice,
		`\nThe data are notes from ${parts.length - unread.length} of ${parts.length} parts. Look at a place again when it decides.${
			unread.length === 0
				? ""
				: `\nNo notes exist for these parts, so look at them yourself: ${unread.join(", ")}`
		}`,
		{ data: notes },
	);
}

export default (async ({ practices }) => {
	const reviewChecks = await parallel(practices.map((practice) => async () => check(practice)));
	return reviewChecks.flatMap((some) => some ?? []);
}) satisfies Workflow;
