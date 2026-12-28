import { agent, judge, type Practice, result, work, z } from "@hephaestus/workflow";

export const meta = {
	name: "Open the issue before committing",
	phases: [{ title: "Compare issue and commit dates" }],
};

export default async function review({ practice }: { practice: Practice }) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const commits = await pr.commits();
	const linked = await pr.linkedIssues();
	if (!commits || !linked) {
		throw new Error("The linked issue or commit record is unavailable.");
	}

	const authored = commits.map((commit) => ({ commit, time: Date.parse(commit.authoredAt) }));
	let first: (typeof authored)[number] | null = null;
	if (authored.every(({ time }) => Number.isFinite(time))) {
		for (const row of authored) {
			if (first === null || row.time < first.time) {
				first = row;
			}
		}
	}
	const items = linked.items.map((item) => {
		const opened = Date.parse(item.createdAt ?? "");
		const openedNoLaterThanFirstCommit =
			first && Number.isFinite(opened) ? opened <= first.time : null;
		return { ...item, openedNoLaterThanFirstCommit };
	});
	const facts = JSON.stringify({
		change,
		firstCommit: first?.commit ?? null,
		items,
		unresolved: linked.unresolved,
		otherRepositories: linked.otherRepositories,
		commitsWithoutAuthorDate: authored
			.filter(({ time }) => !Number.isFinite(time))
			.map(({ commit }) => commit.evidence),
	});
	return agent(
		`${judge(practice)}\nIdentify the issue this change implements, then use its comparison with the first commit.`,
		{
			phase: "Compare issue and commit dates",
			data: z.json().parse(JSON.parse(facts)),
			schema: result,
		},
	);
}
