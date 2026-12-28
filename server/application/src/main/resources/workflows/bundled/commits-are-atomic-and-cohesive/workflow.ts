import {
	decideEach,
	evidence,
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
	name: "Keep each commit to one change",
	phases: [{ title: "Read each commit" }],
};

const verdict = z.discriminatedUnion("says", [
	z.object({ says: z.literal("COHESIVE"), evidence: z.array(evidence).min(1) }),
	z.object({ says: z.literal("MIXED"), problem }),
	z.object({
		says: z.literal("UNSURE"),
		question: z.string().min(1),
		settledBy: z.string().min(1),
	}),
]);

async function check(practice: Practice, person: Person | null): Promise<Result> {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const commits = await pr.commits();
	if (commits === null) {
		throw new Error("The commit record is unavailable.");
	}
	const authored = commits.filter(
		({ parents, message }) => parents.length < 2 && !/^Merge\b/u.test(message),
	);
	if (authored.length === 0) {
		return {
			outcome: "DOES_NOT_APPLY",
			reason: "The captured series contains no authored commits to assess.",
			evidence: [change.evidence],
		};
	}
	const parts = await work.parts({ sources: ["scm.pull-request.diff"] });
	const paths = parts.flatMap((part) => part.paths);
	const facts = authored.map(({ sha, message, files, evidence: place }) => ({
		sha,
		message,
		evidence: place,
		files: files.map(({ path, status, oldPath, additions, deletions }) => ({
			path,
			status,
			oldPath: oldPath ?? null,
			additions: additions ?? null,
			deletions: deletions ?? null,
		})),
	}));
	const checked = await decideEach(
		`Assess each commit’s own subject, body, and files.\n\n${judge(practice, person)}`,
		facts,
		{ phase: "Read each commit", data: { paths }, schema: verdict },
	);
	const problems = checked.flatMap(({ verdict: answer }) =>
		answer.says === "MIXED" ? [answer.problem] : [],
	);
	if (problems.length > 0) {
		return {
			outcome: "NOT_MET",
			reason: "Some commits contain separate pieces of work.",
			problems,
		};
	}
	const open = checked.flatMap(({ verdict: answer }) =>
		answer.says === "UNSURE" ? [{ question: answer.question, settledBy: answer.settledBy }] : [],
	);
	if (open.length > 0) {
		return {
			outcome: "COULD_NOT_DETERMINE",
			reason: "The captured commit records leave some of the work unclear.",
			open,
		};
	}
	return {
		outcome: "MET",
		reason: "Each authored commit contains one logical change.",
		evidence: checked.flatMap(({ verdict: answer }) =>
			answer.says === "COHESIVE" ? answer.evidence : [],
		),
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
