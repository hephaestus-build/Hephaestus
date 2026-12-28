import { agent, judge, type Practice, result, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Write informative commit subjects",
	phases: [{ title: "Read each subject" }],
};

const report = z.object({
	commits: z.array(z.object({ sha: z.string(), assessment: z.string().min(1) })),
	result,
});

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const commits = await pr.commits();
	if (!commits) {
		throw new Error("The commit record is unavailable.");
	}
	const authored = commits
		.filter(
			(commit) =>
				commit.parents.length < 2 && !/^Merge (?:branch|pull request)\b/u.test(commit.message),
		)
		.map(({ sha, message, evidence }) => ({
			sha,
			subject: message.split(/\r?\n/u)[0] ?? "",
			evidence,
		}));
	const facts = JSON.stringify({
		change: pr.record,
		commits: authored,
	});
	const assessment = await agent(`${judge(practice)}\nAssess each subject in order.`, {
		phase: "Read each subject",
		data: z.json().parse(JSON.parse(facts)),
		schema: report,
		check: (answer: z.output<typeof report>) => {
			const seen = new Set(answer.commits.map(({ sha }) => sha));
			return answer.commits.length !== authored.length || authored.some(({ sha }) => !seen.has(sha))
				? "Assess each listed commit once."
				: undefined;
		},
	});
	return assessment.result;
}
