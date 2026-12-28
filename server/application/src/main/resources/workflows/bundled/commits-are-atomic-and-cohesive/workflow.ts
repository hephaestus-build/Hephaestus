import { agent, judge, type Practice, result, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Keep each commit to one change",
	phases: [{ title: "Read each commit" }],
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
	const authored = commits.filter(
		(commit) => commit.parents.length < 2 && !/^Merge\b/u.test(commit.message),
	);
	const pathsInChange = [...pr.change.files.keys()];
	const facts = JSON.stringify({
		change: pr.record,
		commits: authored,
		pathsInChange,
	});
	const assessment = await agent(`${judge(practice)}\nAssess the work in each commit separately.`, {
		phase: "Read each commit",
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
