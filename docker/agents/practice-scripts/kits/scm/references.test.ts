import assert from "node:assert/strict";
import test from "node:test";

import {
	closingReferences,
	issueReferences,
	relatedReferences,
	withoutHtmlComments,
} from "./references.ts";

const OWN = { repository_full_name: "a/mine", pr_url: "https://github.com/a/mine/pull/1" };

void test("comment removal reaches a stable result without joining issue numbers", () => {
	for (const input of ["<!<!-- hidden -->-- #8>", "<!-- one --><!-- two -->", "plain text"]) {
		const stripped = withoutHtmlComments(input);
		assert.equal(withoutHtmlComments(stripped), stripped);
		assert.equal(stripped.includes("<!--"), false);
	}
	assert.deepEqual(issueReferences("#1<!-- template -->2 and #3", OWN).mentioned, [1, 3]);
});

void test("closing references use the same issue-number boundary as ordinary references", () => {
	const text =
		"Fixes #12abc, closes #1.2, resolves #42px. Fixes: #7. Also closes #19! <!-- Fixes #8 -->";
	assert.deepEqual(issueReferences(text, OWN).mentioned, [7, 19]);
	assert.deepEqual(closingReferences(text), [7, 19]);
});

void test("a closing keyword counts only in the author's own prose", () => {
	const text = [
		"> Closes #1",
		"",
		"```",
		"Fixes #2",
		"```",
		"",
		"    Resolves #3",
		"",
		"Closes `the draft` #5, and after `code` closes #4",
		"",
		"~~Closes #6~~ Closes ![diagram](x.png) #7 Closes &lt;!-- old --&gt; #8",
	].join("\n");
	assert.deepEqual(closingReferences(text), [4]);
});

void test("a related reference is the author's own phrase directly before a local issue number", () => {
	const text = [
		"Related to #5. related to: #6",
		"Related to other/repo#7, related to #8px <!-- Related to #9 -->",
		"> Related to #10",
		"",
		"> Quoted claim",
		"Related to #16",
		"",
		"    Related to #17",
		"",
		"Related to",
		"",
		"#18 is unrelated.",
		"",
		"Use `Related to #11` for a partial change; related to `the draft` #19.",
		"",
		"~~Related to #20~~ Related to ![diagram](x.png) #21 Related to &lt;!-- old --&gt; #23 ~frontend Related to [#22](https://gitlab.example.com/g/p/-/issues/22) ~backend",
		"",
		"```md",
		"Related to #12",
		"```",
		"Related to #15; see also #13",
		"~~~",
		"Related to #14",
	].join("\n");
	assert.deepEqual(relatedReferences(text), [5, 6, 22, 15]);
});

void test("the same number can name two issues without making a local closing link", () => {
	const refs = issueReferences(
		"Closes a/b#12, #12 and A/B#12. Related to a/b#7 <!-- a/c#3 -->",
		OWN,
	);
	assert.deepEqual(refs, {
		mentioned: [12],
		closing: [],
		related: [],
		urls: [],
		elsewhere: [
			{ reference: "a/b#12", closing: true },
			{ reference: "a/b#7", closing: false },
		],
	});
	assert.deepEqual(issueReferences("a/b#12", OWN).mentioned, []);
	assert.deepEqual(issueReferences("Closes team/fixes#7", OWN).closing, []);
	const text = "https://github.com/A/Mine/issues/6 https://other.example/a/mine/issues/7";
	assert.deepEqual(issueReferences(text, OWN).urls, [6]);
	assert.deepEqual(issueReferences(text, OWN).elsewhere, []);
});

void test("GitLab requires a project path and recognizes nested work item URLs", () => {
	const own = {
		repository_full_name: "team/sub/app",
		pr_url: "https://git.example/team/sub/app/-/merge_requests/1",
	};
	const refs = issueReferences(
		"Fixes docs#1, team/sub/web#2, app#4, !7 and https://git.example/team/sub/web/-/work_items/9 https://git.example/team/sub/app/-/issues/8",
		own,
	);
	assert.deepEqual(refs.elsewhere, [
		{ reference: "team/sub/web#2", closing: false },
		{ reference: "team/sub/web#9", closing: false },
	]);
	assert.deepEqual(refs.urls, [8]);
	assert.equal(refs.ambiguous, "docs#1");
	assert.equal(
		issueReferences("`docs#7` [page](docs/setup.md#1) team/docs#7", own).ambiguous,
		undefined,
	);
	assert.deepEqual(refs.mentioned, []);
	assert.deepEqual(issueReferences("<!-- hint --> Closes org/lib#7", own).elsewhere, [
		{ reference: "org/lib#7", closing: true },
	]);
	const mixed = issueReferences(
		[
			"C#12 PR#3 api#1 docs/setup.md#1-install [page](docs/setup.md#1)",
			"`team/api#2` and `Closes #4`",
			"```",
			"Fixes group/docs#3",
			"```",
			"Escape `<!--`. Closes #5. Closes team/docs#7",
			"[Issue](https://git.example/team/doc/-/issues/8)",
			"<!-- Closes org/docs#9",
		].join("\n"),
		own,
	);
	assert.deepEqual(mixed.mentioned, [4, 5]);
	assert.deepEqual(mixed.elsewhere, [
		{ reference: "team/docs#7", closing: true },
		{ reference: "team/doc#8", closing: false },
		{ reference: "org/docs#9", closing: true },
	]);
});
