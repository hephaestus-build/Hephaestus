import {
	agent,
	judge,
	parallel,
	result,
	work,
	z,
	type Person,
	type Practice,
	type Workflow,
} from "@hephaestus/workflow";

export const meta = {
	name: "Open the issue before committing",
	phases: [{ title: "Compare issue and commit dates" }],
};

async function check(practice: Practice, person: Person | null) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const commits = await pr.commits();
	const linked = await pr.linkedIssues();
	const dated = (commits ?? []).map((commit) => ({ commit, time: Date.parse(commit.authoredAt) }));
	const first = dated.every(({ time }) => Number.isFinite(time))
		? dated.toSorted((a, b) => a.time - b.time)[0]
		: undefined;

	const items = (linked?.items ?? []).map((item) => {
		const opened = Date.parse(item.createdAt ?? "");
		const openedNoLaterThanFirstCommit =
			first && Number.isFinite(opened) ? opened <= first.time : null;
		return { ...item, openedNoLaterThanFirstCommit };
	});
	const facts = JSON.stringify({
		change,
		firstCommit: first?.commit ?? null,
		items,
		unresolved: linked?.unresolved,
		otherRepositories: linked?.otherRepositories,
		commitsWithoutAuthorDate: dated
			.filter(({ time }) => !Number.isFinite(time))
			.map(({ commit }) => commit.evidence),
	});
	return agent(
		`${judge(practice, person)}\nIdentify the issue this change implements, then use its comparison with the first commit.`,
		{
			phase: "Compare issue and commit dates",
			data: z.json().parse(JSON.parse(facts)),
			schema: result,
			label: person?.name,
		},
	);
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
