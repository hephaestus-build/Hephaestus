import {
	defineWorkflow,
	type ReviewOptions,
	listWithin,
	type ReviewLead,
} from "@hephaestus/practice-scripts";
import { branchIssueReferences, issueReferences, scm } from "@hephaestus/practice-scripts/scm";

export const LABELS = {
	"closing-reference":
		"An issue number that the provider records as a closing link, or that a closing keyword in the body names.",
	"issue-reference":
		"An issue number that the title, the body or the source branch names without a closing keyword.",
	"qualified-issue-reference":
		"An issue number that the title or the body names together with the path of its repository.",
	"linked-issue":
		"An issue target in the captured linked work items, with its own URL and contents.",
	"linked-issue-left-out":
		"An issue in the captured linked work items that Hephaestus may not read, so its address and contents are unknown.",
};
type ReferenceKind = keyof typeof LABELS;

export default defineWorkflow(async (ctx) => {
	const options = await ctx.read<ReviewOptions>("read-change", async (from) => {
		const work = scm(from, "scm.pull_request");
		const { item: metadata } = work;
		const capture = await work.linkedIssues();
		const titleRefs = issueReferences(work.item.title ?? "", work.item);
		const linked = capture?.items ?? null;
		const rows: ReviewLead[] = [];
		const references = new Set<string>();
		const row = (
			record: string,
			kind: ReferenceKind,
			facts: { number: number; target: string } & Record<string, string | number | boolean>,
		) => {
			references.add(`${facts.target}#${String(facts.number)}`);
			rows.push({ at: { record }, label: LABELS[kind], facts });
		};
		const add = (record: string, where: string, numbers: number[], closing: boolean) => {
			for (const number of numbers) {
				row(record, closing ? "closing-reference" : "issue-reference", {
					number,
					target: metadata.repository_full_name,
					where,
				});
			}
		};
		const qualified = (record: string, where: string, source: string) => {
			for (const { reference } of issueReferences(source, metadata).elsewhere) {
				const split = reference.lastIndexOf("#");
				row(record, "qualified-issue-reference", {
					number: Number(reference.slice(split + 1)),
					target: reference.slice(0, split),
					where,
				});
			}
		};
		const leftOut = (linked ?? []).filter((item) => item.leftOut === true).length;
		for (const item of linked ?? []) {
			const mentioned = item.leftOut === true ? "linked-issue-left-out" : "linked-issue";
			row(
				"linked_work_items.json",
				item.how === "closesOnMerge" ? "closing-reference" : mentioned,
				{
					number: item.number,
					target: item.url ?? "unknown",
					where: `linked_work_items.json (how: ${item.how ?? "not recorded"})`,
					...(item.leftOut === true ? { textLeftOut: true } : { title: item.title }),
					state: item.state ?? "",
					inLinkedItems: true,
				},
			);
		}
		const title = metadata.title ?? "";
		const body = metadata.body ?? "";
		const { source_branch: branch } = metadata;
		add(
			"metadata.json",
			"metadata.json (title)",
			[...titleRefs.mentioned, ...titleRefs.urls],
			false,
		);
		qualified("metadata.json", "metadata.json (title)", title);
		const { closing, mentioned, urls, ambiguous } = issueReferences(body, metadata);
		const uncertain = titleRefs.ambiguous ?? ambiguous;
		add("description.md", "description.md", closing, true);
		add(
			"description.md",
			"description.md",
			[...mentioned, ...urls].filter((n) => !closing.includes(n)),
			false,
		);
		qualified("description.md", "description.md", body);
		add("metadata.json", "metadata.json (source_branch)", branchIssueReferences(branch), false);
		for (const link of capture?.otherRepositories ?? []) {
			if (!references.has(link.reference)) {
				rows.push({
					at: { record: "linked_work_items.json" },
					label: `Hephaestus did not read ${link.reference}.`,
				});
				references.add(link.reference);
			}
		}
		const directions: string[] = [];
		if (uncertain !== undefined) {
			directions.push(
				`The text contains \`${uncertain}\`. Hephaestus cannot tell whether this names an issue.`,
			);
		}
		if (references.size > 0) {
			directions.push(
				`Issue-shaped references and captured targets: ${listWithin([...references], 260)}.`,
			);
		} else if (uncertain === undefined) {
			directions.push(
				"No issue reference in the title, body or branch. Read commits.json for a reference in history.",
			);
		}
		directions.push(
			linked === null
				? "linked_work_items.json was not captured. Report a collection gap if the criterion needs a target."
				: `${String(linked.length)} linked issue(s) captured. This partial capture cannot prove that an unresolved issue does not exist or that the repository tracks no issues.`,
			"Authored references and captured targets are separate leads. A matching number alone never identifies the same issue across repositories or providers. Use the captured target URL and contents.",
			...(leftOut > 0
				? [
						`${String(leftOut)} linked issue(s) may not be read: their title, text and address were left out of the capture. The link itself is recorded. Do not say that such an issue has no title, no text or no address.`,
					]
				: []),
		);
		return {
			leads: rows.slice(0, 20),
			limitations:
				rows.length > 20
					? [{ what: "issue reference leads", count: rows.length - 20, reason: "selection" }]
					: [],
			facts: {
				...(uncertain === undefined
					? {
							referencesFound: references.size,
							closingReferences: rows.filter((lead) => lead.label === LABELS["closing-reference"])
								.length,
						}
					: {}),
				providerClosingLinks: (linked ?? []).filter((item) => item.how === "closesOnMerge").length,
				linkedWorkItems: linked?.length ?? -1,
			},
			directions: [
				...((capture?.otherRepositories.length ?? 0) > 0
					? [
							"First check whether the practice applies. Look for a revert, bot release notes, quotations, code or examples. Choose Met if the work itself proves the criterion. If you need the unread issue, submit NO_ACCESS. Never choose Not met for what you could not read.",
						]
					: []),
				...directions,
				...(capture?.otherRepositories ?? []).map(
					(link) => `Hephaestus did not read ${link.reference}.`,
				),
			].slice(0, 10),
		};
	});
	await ctx.each(ctx.assignments, async (assignment) => {
		await ctx.review("check-practice", assignment, options);
	});
});
