import {
	decideEach,
	parallel,
	judge,
	type Person,
	type Practice,
	type Workflow,
	problem,
	type Result,
	work,
	z,
} from "@hephaestus/workflow";

export const meta = {
	name: "Write informative commit subjects",
	phases: [{ title: "Read each subject" }],
};

const verdict = z.discriminatedUnion("says", [
	z.object({ says: z.literal("SPECIFIC") }),
	z.object({ says: z.literal("VAGUE"), problem }),
]);

async function check(practice: Practice, person: Person | null): Promise<Result> {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const commits = await pr.commits();
	if (commits === null) {
		throw new Error("The commit record is unavailable.");
	}
	const authored = commits
		.filter(
			({ parents, message }) =>
				parents.length < 2 && !/^Merge (?:branch|pull request)\b/u.test(message),
		)
		.map(({ sha, message, evidence }) => ({
			sha,
			subject: message.split(/\r?\n/u)[0] ?? "",
			evidence,
		}));
	if (authored.length === 0) {
		return {
			outcome: "DOES_NOT_APPLY",
			reason: "The captured series contains no authored commit subjects.",
			evidence: [change.evidence],
		};
	}
	const checked = await decideEach(
		`Decide whether each subject names a specific action and object.\n\n${judge(practice, person)}`,
		authored,
		{
			phase: "Read each subject",
			schema: verdict,
			tools: false,
		},
	);
	const problems = checked.flatMap(({ verdict: answer }) =>
		answer.says === "VAGUE" ? [answer.problem] : [],
	);
	return problems.length > 0
		? {
				outcome: "NOT_MET",
				reason: `${problems.length.toString()} of ${authored.length.toString()} commit subjects lack specific information.`,
				problems,
			}
		: {
				outcome: "MET",
				reason: `All ${authored.length.toString()} commit subjects name a specific change.`,
				evidence: authored.map((commit) => commit.evidence),
			};
}

export default (async ({ practices }) => {
	const answers = await parallel(
		practices.flatMap((practice) =>
			(practice.people.length === 0 ? [null] : practice.people).map((person) => async () => ({
				...(await check(practice, person)),
				practice: practice.key,
				person: person?.id ?? null,
			})),
		),
	);
	return answers.filter((answer) => answer !== null);
}) satisfies Workflow;
