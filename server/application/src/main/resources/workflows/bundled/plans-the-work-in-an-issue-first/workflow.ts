import {
	agent,
	judge,
	perPerson,
	reviewCheck,
	work,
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
	const data = {
		change,
		firstCommit: first?.commit ?? null,
		items,
		unresolved: linked?.unresolved,
		otherRepositories: linked?.otherRepositories,
		commitsWithoutAuthorDate: dated
			.filter(({ time }) => !Number.isFinite(time))
			.map(({ commit }) => commit.evidence),
	};
	return agent(
		`${judge(practice, person)}\nIdentify the issue this change implements, then use its comparison with the first commit.`,
		{
			phase: "Compare issue and commit dates",
			data,
			schema: reviewCheck,
			label: person?.name,
		},
	);
}

export default (async ({ practices }) => perPerson(practices, check)) satisfies Workflow;
