import {
	decideEach,
	perPerson,
	judge,
	type Person,
	type Practice,
	type Workflow,
	finding,
	type ReviewCheck,
	work,
	z,
} from "@hephaestus/workflow";

export const meta = {
	name: "Write informative commit subjects",
	phases: [{ title: "Read each subject" }],
};

const verdict = z.discriminatedUnion("says", [
	z.object({ says: z.literal("SPECIFIC") }),
	z.object({ says: z.literal("VAGUE"), finding }),
]);

async function check(practice: Practice, person: Person | null): Promise<ReviewCheck> {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const commits = await pr.commits({ excludeMerges: true });
	if (commits === null) {
		throw new Error("The commit record is unavailable.");
	}
	const authored = commits.map(({ sha, message, evidence }) => ({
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
	const findings = checked.flatMap(({ verdict: answer }) =>
		answer.says === "VAGUE" ? [answer.finding] : [],
	);
	return findings.length > 0
		? {
				outcome: "NOT_MET",
				reason: `${findings.length.toString()} of ${authored.length.toString()} commit subjects lack specific information.`,
				findings,
			}
		: {
				outcome: "MET",
				reason: `All ${authored.length.toString()} commit subjects name a specific change.`,
				evidence: authored.map((commit) => commit.evidence),
			};
}

export default (async ({ practices }) => perPerson(practices, check)) satisfies Workflow;
