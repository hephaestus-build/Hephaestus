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
	name: "Link the change to its issue",
	phases: [{ title: "Match issue references to targets" }],
};

function targetKey(origin: string, repository: string, number: number) {
	return `${origin.toLowerCase()}/${repository.toLowerCase()}#${number}`;
}

function issueTarget(url: string) {
	const match =
		/^(?<origin>https?:\/\/[^/]+)\/(?<repository>.+?)\/(?:-\/)?(?:issues|work_items)\/(?<number>\d+)(?:[?#].*)?$/iu.exec(
			url,
		);
	const { origin, repository, number } = match?.groups ?? {};
	if (origin === undefined || repository === undefined || number === undefined) {
		return null;
	}
	return targetKey(origin, repository, Number(number));
}

async function check(practice: Practice, person: Person | null) {
	const pr = work.as("scm.pull_request");
	const change = pr.record;
	const linked = await pr.linkedIssues();
	const commits = await pr.commits();

	const origin = /^https?:\/\/[^/]+/iu.exec(change.pr_url)?.[0] ?? "";
	const refs = [
		{ text: change.title ?? "", evidence: pr.evidence("title") },
		{ text: change.body ?? "", evidence: pr.evidence("body") },
		...(commits ?? []).map(({ message, evidence }) => ({ text: message, evidence })),
	];
	const named = refs.flatMap(({ text, evidence }) =>
		[
			...text
				.replaceAll(/<!--[\s\S]*?-->/gu, " ")
				.matchAll(
					/https?:\/\/[^\s<>()[\],]+\/(?:issues|work_items)\/\d+|(?<![\w/.-])(?:(?<repo>[\w.-]+(?:\/[\w.-]+)+))?#(?<number>[1-9]\d*)(?![\w]|\.\d)/gu,
				),
		].map((match) => ({
			text: match[0],
			key:
				match.groups?.number === undefined
					? issueTarget(match[0])
					: targetKey(
							origin,
							match.groups.repo ?? change.repository_full_name,
							Number(match.groups.number),
						),
			evidence,
		})),
	);
	const branch = /(?:^|\/)(?<number>[1-9]\d*)-/u.exec(change.source_branch);
	if (branch) {
		named.push({
			text: branch[0],
			key: targetKey(origin, change.repository_full_name, Number(branch.groups?.number)),
			evidence: pr.evidence("source_branch"),
		});
	}
	const items = (linked?.items ?? []).map((item) => ({
		...item,
		key: item.url === undefined ? null : issueTarget(item.url),
	}));
	const references = named.map((ref) => ({
		...ref,
		target: items.findIndex((item) => item.key !== null && item.key === ref.key),
	}));
	const facts = JSON.stringify({
		change,
		references,
		items,
		unresolved: linked?.unresolved,
		otherRepositories: linked?.otherRepositories,
	});
	return agent(
		`${judge(practice, person)}\nVerify each plausible reference against its own issue. A target index of -1 means no captured match.`,
		{
			phase: "Match issue references to targets",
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
