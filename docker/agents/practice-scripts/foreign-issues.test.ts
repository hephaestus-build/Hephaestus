import assert from "node:assert/strict";
import { test } from "node:test";

import { event, runBundled } from "./run-bundled.ts";

const practices = [
	"links-the-change-to-its-issue",
	"plans-the-work-in-an-issue-first",
	"merge-confirms-the-linked-issue-outcome",
	"honours-linked-issue-acceptance-criteria",
	"states-how-to-verify-the-change",
	"ready-and-traceable-handoff",
	"defers-review-asks-into-tracked-work",
] as const;

function discussion(reply: string, author = "dev") {
	return {
		comments: [
			{ author: "reviewer", body: "Please add a test", createdAt: "2026-01-01T00:00:00Z" },
			{ author, body: reply, createdAt: "2026-01-02T00:00:00Z" },
		],
	};
}

function checkShortForm(review: Awaited<ReturnType<typeof runBundled>>, index: number) {
	assert.equal(
		review.directions?.includes(
			"The text contains `docs#7`. Hephaestus cannot tell whether this names an issue.",
		),
		true,
	);
	assert.doesNotMatch(JSON.stringify(review.directions), /no issue reference|no reference/iu);
	for (const fact of [
		"referencesFound",
		"closingReferences",
		"issueMentionSyntaxCandidateCount",
		"asksNamingAnIssueInReply",
	]) {
		assert.equal(review.facts?.[fact], undefined);
	}
	if (index === 6) {
		assert.ok(review.leads?.[0]);
		assert.equal(review.leads[0].facts?.issueNamedInReply, undefined);
	}
}

for (const [index, slug] of practices.entries()) {
	void test(`${slug} keeps the issue's repository`, async () => {
		for (const scenario of [
			...([0, 5, 6].includes(index) ? ["short"] : []),
			"closing",
			"title",
			"both",
			"bot",
			"many",
			"revert",
			"code",
			"quotation",
		]) {
			const closing = scenario === "closing";
			let title = scenario === "title" ? "Fix org/lib#7" : "Fix export";
			if (scenario === "revert") {
				title = "Revert export";
			}
			let body = closing ? "Closes org/lib#7" : "Release notes mention org/lib#7";
			if (scenario === "code") {
				body = "```\nCloses org/lib#7\n```";
			}
			if (scenario === "quotation") {
				body = "> org/lib#7 requires CSV export.";
			}
			if (scenario === "revert") {
				body = "Reverts the change for org/lib#7.";
			}
			if (scenario === "title") {
				body = "Fix export";
			}
			if (scenario === "both") {
				body = "Closes #7. See also org/lib#7.";
			}
			if (scenario === "short") {
				body = "Closes docs#7";
			}
			const linked = {
				workItems:
					scenario === "both"
						? [
								{
									number: 7,
									title: "Improve export",
									body: "- [ ] Export the selected rows",
									how: "closesOnMerge",
									url: "https://example.org/team/project/issues/7",
								},
							]
						: [],
				otherRepositories:
					scenario === "code" || scenario === "short"
						? []
						: [
								{ reference: "org/lib#7", closing },
								...(scenario === "many"
									? Array.from({ length: 19 }, (_, i) => ({
											reference: `org/lib#${String(8 + i)}`,
											closing: false,
										}))
									: []),
							],
			};
			const author = scenario === "bot" ? "dependabot[bot]" : "dev";
			const review = await runBundled(slug, {
				inputs: event("scm.pull_request.merged"),
				item: {
					author,
					title,
					body,
					is_merged: true,
				},
				context: {
					"linked_work_items.json": JSON.stringify(linked),
					...(scenario === "both"
						? { "linked_work_items/7.md": "Improve export\n- [ ] Export the selected rows" }
						: {}),
					"description.md": body,
					"metadata.json": JSON.stringify({ title, body }),
					"commits.json": JSON.stringify({ commits: [] }),
					"general_comments.json": discussion(
						scenario === "short" ? "Follow up in docs#7" : "Follow up in org/lib#7",
						author,
					),
				},
			});
			if (scenario === "short") {
				checkShortForm(review, index);
				continue;
			}
			if (scenario === "code") {
				assert.doesNotMatch(JSON.stringify(review.directions), /did not read org\/lib#7/u);
				continue;
			}
			if (index < 3) {
				assert.match(JSON.stringify(review.directions), /NO_ACCESS/u);
				assert.ok(
					review.leads?.some(
						(lead) =>
							"record" in lead.at &&
							lead.at.record === (scenario === "title" ? "metadata.json" : "description.md") &&
							JSON.stringify(lead).includes("org/lib"),
					) === true,
				);
			}
			if (index === 4) {
				assert.match(
					JSON.stringify(review.directions),
					/NO_ACCESS.*Never choose Not met for what you could not read/u,
				);
			}
			if (index === 3 && scenario === "both") {
				assert.equal(review.facts?.linkedIssueBodyPresent, 1);
				assert.equal(review.facts.acceptanceCriteriaBlockPresent, 1);
				assert.equal(review.facts.acceptanceCriteriaCheckboxes, 1);
			} else if (index === 3) {
				for (const fact of [
					"linkedIssueBodyPresent",
					"acceptanceCriteriaBlockPresent",
					"acceptanceCriteriaCheckboxes",
				]) {
					assert.equal(review.facts?.[fact], undefined);
				}
			}
			if (index < 5) {
				assert.ok(review.directions?.includes("Hephaestus did not read org/lib#7.") === true);
			}
			if (index === 5 && scenario === "title") {
				// This practice searches the description, commits and branch.
				assert.equal(review.facts?.issueMentionSyntaxCandidateCount, 0);
			} else if (index === 5) {
				assert.match(JSON.stringify(review.directions), /org\/lib#7/u);
			}
			if (index === 6) {
				assert.equal(review.facts?.asksNamingAnIssueInReply, 1);
			}
		}
	});
}
