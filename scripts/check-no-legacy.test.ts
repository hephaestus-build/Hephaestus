import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { describe, it } from "node:test";

import { environmentForGitFixture } from "./lib/git-environment.ts";
import { RETIRED_NAME } from "./lib/retired-name.ts";

import { check, findings, refusedOnWindows } from "./check-no-legacy.ts";

const server = "server/application/src/main/java/example/Settings.java";
const route = "webapp/src/routes/previous.tsx";
await describe("owned source and configuration", async () => {
	for (const [file, source] of [
		[server, "@Deprecated\nclass Settings {}"],
		[server, '@java.lang.Deprecated(since = "1.0")\nclass Settings {}'],
		["webapp/src/lib/old.ts", "/** @deprecated Use current. */\nexport const old = 1;"],
		[server, '@DeprecatedConfigurationProperty(replacement = "current")'],
		[server, 'new ConfigurationPropertyNameAliases("current", "old")'],
		[server, '@JsonAlias("old")'],
		["scripts/setting.ts", "const token = process.env.CURRENT ?? process.env.OLD;"],
		[server, 'environment.getProperty("current", environment.getProperty("old"))'],
		["server/application/src/main/resources/application.yml", `key: \${CURRENT:\${OLD:}}`],
		[
			"deploy/chart/hephaestus/templates/server.yaml",
			"{{ .Values.current | default .Values.old }}",
		],
		["deploy/chart/hephaestus/templates/server.yaml", "{{ coalesce .Values.current .Values.old }}"],
	] satisfies [string, string][]) {
		await it(`rejects ${source}`, () => assert.ok(findings(file, source).length > 0));
	}
	for (const [file, source] of [
		[
			"server/generated-clients/src/main/resources/graphql/github/schema.github.graphql",
			'field: String @deprecated(reason: "upstream")',
		],
		["server/application/src/test/java/example/Test.java", "@Deprecated class Fixture {}"],
		["webapp/src/api/types.gen.ts", "/** @deprecated */ type Generated = string;"],
		[
			"server/application/src/main/java/de/tum/cit/aet/hephaestus/context/integrations/github/entities/items/jackson/GitHubIssueMixin.java",
			'@JsonAlias("issueState")',
		],
		[
			"server/application/src/main/resources/application.yml",
			`issuer: \${ISSUER:http://localhost:\${PORT:8080}}`,
		],
	] satisfies [string, string][]) {
		await it(`permits the current external contract or ordinary default in ${file}`, () =>
			assert.deepEqual(findings(file, source), []));
	}
});
await describe("route, server and docs redirects", async () => {
	for (const [file, source] of [
		[
			route,
			'createFileRoute("/previous")({ beforeLoad: () => { throw redirect({ to: "/current" }); } });',
		],
		[server, "response.setStatus(HttpStatus.PERMANENT_REDIRECT.value());"],
		[server, 'return "forward:/current";'],
		["webapp/docker/nginx.conf", "return 308 /current;"],
		["docs/previous.mdx", "---\nredirect_to: /current\n---"],
		["docs/previous.mdx", '<meta http-equiv="refresh" content="0; url=/current" />'],
		["docs/src/pages/previous.tsx", '<Redirect to="/current" />'],
		[
			"docs/src/lib/other-redirects.ts",
			'export const config = { redirects: { "/old": "/current" } };',
		],
	] satisfies [string, string][]) {
		await it(`rejects ${source}`, () => assert.ok(findings(file, source).length > 0));
	}
	await it("permits login redirects only under the authentication and OAuth packages", () => {
		const redirect = 'return new RedirectView("/login", false);';
		for (const folder of [
			"accounts/signin/web",
			"accounts/signin/oauth",
			"context/connections/connection/oauth",
		]) {
			assert.deepEqual(findings(server.replace("example", folder), redirect), []);
		}
		for (const folder of [
			"accounts/account/auth",
			"accounts/signin",
			"accounts/account/access",
			"context/connections/connection",
			"core/auth",
			"integration/core/oauth",
		]) {
			assert.ok(
				findings(server.replace("example", folder), redirect).some(
					(item) => item.rule === "path-alias",
				),
			);
		}
	});
	await it("permits authentication and current landing routes", () => {
		assert.deepEqual(
			findings(
				route,
				'beforeLoad: () => { if (!authenticated) throw redirect({ to: "/login" }); }, component: Page',
			),
			[],
		);
		assert.deepEqual(
			findings(
				"webapp/src/routes/index.tsx",
				'beforeLoad: () => { throw redirect({ to: "/home" }); }',
				["webapp/src/routes/index.tsx", "webapp/src/routes/home.tsx"],
			),
			[],
		);
	});
});
const redirectTo = (id: string, to: string) =>
	`createFileRoute("${id}")({ beforeLoad: () => { throw redirect({ to: "${to}" }); } });`;
await describe("a route of a module", async () => {
	const moduleRoute = "webapp/src/modules/learning/entry/learning.route.tsx";
	await it("is refused when it only sends the reader to another address", () => {
		for (const source of [
			redirectTo("/_authenticated/previous", "/current"),
			redirectTo("/_authenticated/previous/", "/current/page"),
			redirectTo("/_authenticated/previous/", "/previous-work"),
			redirectTo("/_authenticated/previous/", "/previous/"),
		]) {
			assert.ok(
				findings(moduleRoute, source).some(({ rule }) => rule === "route-alias"),
				source,
			);
		}
	});
	await it("may open a page below its own section", () => {
		assert.deepEqual(
			findings(
				moduleRoute,
				redirectTo(
					"/_authenticated/w/$workspaceSlug/learning/",
					"/w/$workspaceSlug/learning/outcomes",
				),
			),
			[],
		);
	});
});
await it("scans tracked and untracked source through the real git boundary", () => {
	const root = mkdtempSync(path.join(tmpdir(), "no-legacy-"));
	try {
		execFileSync("git", ["init", "--quiet"], {
			cwd: root,
			env: environmentForGitFixture(),
			stdio: "pipe",
		});
		mkdirSync(path.join(root, "scripts"));
		writeFileSync(path.join(root, "scripts/current.ts"), "export const current = true;\n");
		assert.deepEqual(check(root), []);
		writeFileSync(
			path.join(root, "scripts/previous.ts"),
			"/** @deprecated */\nexport const previous = true;",
		);
		assert.ok(check(root).some((error) => error.includes("source-deprecation")));
		mkdirSync(path.join(root, "docs/public/previous"), { recursive: true });
		writeFileSync(
			path.join(root, "docs/public/previous/index.html"),
			'<meta http-equiv="refresh" content="0; url=/current">',
		);
		assert.ok(check(root).some((error) => error.includes("docs-redirect")));
	} finally {
		rmSync(root, { recursive: true, force: true });
	}
});

await it("does not mistake a path default for an alias", () => {
	const source = `cache="\${TRIVY_CACHE_DIR:-$HOME/.cache/trivy}"`;
	assert.deepEqual(findings(".github/actions/download/action.yml", source), []);
});
await it("rejects the common permanent redirect forms and component disguises", () => {
	for (const [file, source] of [
		[server, "response.setStatus(HttpStatus.MOVED_PERMANENTLY.value());"],
		[server, "response.setStatus(HttpServletResponse.SC_PERMANENT_REDIRECT);"],
		[server, 'response.sendRedirect("/current");'],
		["webapp/docker/nginx.conf", "return 301 https://example.test/current;"],
		["webapp/docker/nginx.conf", "return 308 $old_destination;"],
		["webapp/docker/nginx.conf", "rewrite ^/previous$ /current permanent;"],
		[route, 'beforeLoad: () => { return redirect({to: "/current"}); }, component: () => null'],
		[
			"webapp/src/routes/previous/index.tsx",
			'beforeLoad: () => { throw redirect({to: "/current"}); }',
		],
	] satisfies [string, string][]) {
		assert.ok(findings(file, source).length > 0, source);
	}
	const current = 'if ($workspace_redirect != "") { return 308 $workspace_redirect; }';
	assert.ok(
		findings("deploy/chart/hephaestus/templates/workspace-routing.yaml", current).some(
			(finding) => finding.rule === "path-alias",
		),
	);
});

await it("findings do not depend on checkout line endings", () => {
	const text = "/** @deprecated */\nexport const previous = true;\n";
	assert.deepEqual(
		findings("scripts/previous.ts", text),
		findings("scripts/previous.ts", text.replaceAll("\n", "\r\n")),
	);
});
await it("a route redirect cannot hide behind an import name or expression body", () => {
	const source =
		'import { redirect as move } from "@tanstack/react-router";\nconst Route = {beforeLoad: () => move({to: "/current"})};';
	assert.ok(findings(route, source).some((finding) => finding.rule === "route-alias"));
});

await it("a comparison with a permanent redirect is no redirect, and one beside it is refused", () => {
	const comparison = "return answer.getStatusCode().isSameCodeAs(HttpStatus.MOVED_PERMANENTLY);";
	assert.deepEqual(findings(server, comparison), []);
	assert.equal(
		findings(server, `${comparison}\nreturn ResponseEntity.status(HttpStatus.MOVED_PERMANENTLY);`)
			.length,
		1,
	);
});
await it("numeric Java redirects and absolute redirect views are refused", () => {
	for (const source of [
		"response.setStatus(308);",
		"ResponseEntity.status(301);",
		"HttpStatus.valueOf(308);",
		'return "redirect:https://example.test/current";',
	]) {
		assert.ok(findings(server, source).some((finding) => finding.rule === "path-alias"));
	}
});

await it("parentheses cannot hide route redirect expression bodies", () => {
	for (const expression of [
		'redirect({to: "/current"})',
		'(redirect({to: "/current"}))',
		'( ( redirect({to: "/current"}) ) )',
	]) {
		assert.ok(
			findings(route, `const Route = {beforeLoad: () => ${expression}};`).some(
				(finding) => finding.rule === "route-alias",
			),
		);
	}
});

await it("refuses a redirect outside the one redirect map in each docs form", () => {
	for (const [file, source] of [
		["docs/src/lib/redirects.ts", 'export const config = { redirects: { "/old": "/current" } };'],
		["docs/src/pages/old.astro", '<meta http-equiv="refresh" content="0;url=/current">'],
		["docs/src/components/old.tsx", 'useEffect(() => location.replace("/current"));'],
		["docs/redirects.json", '{"redirects":[{"from":"/old","to":"/current"}]}'],
	] satisfies [string, string][]) {
		const found = findings(file, source);
		assert.ok(
			found.some((finding) => finding.rule === "docs-redirect"),
			source,
		);
	}
});

await it("keeps released docs addresses only through the one redirect map", () => {
	const map = 'export const RELEASED_REDIRECTS = {"/admin/old": "/admin/current"};';
	assert.deepEqual(findings("docs/src/lib/released-redirects.ts", map), []);
	assert.deepEqual(findings("docs/astro.config.ts", "redirects: RELEASED_REDIRECTS,"), []);
	assert.deepEqual(
		findings(
			"docs/astro.config.ts",
			"redirects: Object.fromEntries(\n\t\tObject.entries(RELEASED_REDIRECTS).map(([from, to]) => [from, to]),\n\t),",
		),
		[],
	);
	assert.ok(
		findings(
			"docs/astro.config.ts",
			'redirects: RELEASED_REDIRECTS,\nconst extra = {redirects: {"/old": "/current"}};',
		).some((finding) => finding.rule === "docs-redirect"),
	);
	assert.ok(
		findings(
			"docs/src/lib/other-redirects.ts",
			'const config = {redirects: {"/old": "/current"}};',
		).some((finding) => finding.rule === "docs-redirect"),
	);
});

await it("only the renamed-slug redirect of the workspace filter is a current flow", () => {
	const file =
		"server/application/src/main/java/de/tum/cit/aet/hephaestus/organizations/workspaces/context/WorkspaceContextFilter.java";
	const original = readFileSync(path.join(import.meta.dirname, "../", file), "utf8");
	const redirect = "response.setStatus(HttpStatus.PERMANENT_REDIRECT.value());";
	assert.deepEqual(findings(file, original), []);
	assert.ok(
		findings(file, original.replace(redirect, `${redirect}\n        ${redirect}`)).some(
			(finding) => finding.rule === "path-alias",
		),
	);
	assert.ok(
		findings(
			file,
			original.replaceAll(
				"workspaceSlugHistoryRepository.findFirstByOldSlugOrderByChangedAtDesc(",
				"lookup(",
			),
		).some((finding) => finding.rule === "path-alias"),
	);
	assert.ok(findings(server, redirect).some((finding) => finding.rule === "path-alias"));
});

const retired = (file: string, source: string) =>
	findings(file, source).filter((finding) => finding.rule === "retired-name");
await describe("the retired short name", async () => {
	for (const [file, source] of [
		[".changeset/answer.md", `${RETIRED_NAME} reads the thread.`],
		["docs/decisions/0057-one-conversation.md", `${RETIRED_NAME} answered.`],
		["AGENTS.md", `Explain ${RETIRED_NAME} in full.`],
		[".agents/skills/example/SKILL.md", `Write about ${RETIRED_NAME}.`],
		["docs/user/ask.mdx", `Ask ${RETIRED_NAME} about a review.`],
		["webapp/src/components/Panel.tsx", `<p>${RETIRED_NAME}'s answer</p>`],
		[server, `throw new IllegalStateException("${RETIRED_NAME} turn is running");`],
		["webapp/src/components/Panel.test.tsx", `it("${RETIRED_NAME} answers", () => {});`],
		[
			"runtime/src/reviews/workflows/author.ts",
			`- Never call yourself ${RETIRED_NAME}, mentor, assistant or agent. Earlier "${RETIRED_NAME}" means you; use Hephaestus.`,
		],
		["docs/contributor/words.mdx", `\`${RETIRED_NAME}\` is retired as a name.`],
		["webapp/src/Logo.tsx", `<span className="accent">${RETIRED_NAME}</span>aestus`],
	] satisfies [string, string][]) {
		await it(`refuses it in ${file}`, () => assert.equal(retired(file, source).length, 1));
	}
	for (const [file, source] of [
		["docs/user/ask.mdx", "Ask Hephaestus about a review."],
		["scripts/tools.ts", 'const host = "heph-coord"; // heph_* stays a Slack identifier.'],
		["CHANGELOG.md", `- ${RETIRED_NAME} reads the thread.`],
		["MIGRATION.md", `${RETIRED_NAME} keeps its history.`],
		[".changeset/pre/answer.md", `${RETIRED_NAME} reads the thread.`],
	] satisfies [string, string][]) {
		await it(`permits ${source} in ${file}`, () => assert.deepEqual(retired(file, source), []));
	}
	await it("accepts the shipped vocabulary without exceptions", () => {
		const file = "docs/contributor/practice-feedback-language.mdx";
		const original = readFileSync(path.join(import.meta.dirname, "../", file), "utf8");
		assert.deepEqual(retired(file, original), []);
		const appended = `${original}\n${RETIRED_NAME} answers. Ask ${RETIRED_NAME} about a review.\n`;
		const lines = retired(file, appended).map(({ line }) => line);
		assert.deepEqual(lines, [original.split("\n").length + 1]);
	});
});

// Joined, because the gate reads this file too.
const former = (separator: string) => ["dead", "letter"].join(separator);
const compound = ["Dead", "Letter"].join("");
await describe("the former name of a failed event", async () => {
	for (const [file, source] of [
		["server/openapi.yaml", `  /admin/${former("-")}s:`],
		["webapp/src/api/types.gen.ts", `export type ${compound} = {};`],
		["deploy/chart/hephaestus/files/hephaestus-alerts.yml", `alert: HephaestusInbox${compound}`],
		["docs/admin/monitoring.mdx", `The counter counts the ${former(" ")}s.`],
	] satisfies [string, string][]) {
		await it(`rejects ${source}`, () =>
			assert.deepEqual(
				findings(file, source).map(({ rule }) => rule),
				["failed-event"],
			));
	}
	for (const file of [
		"CHANGELOG.md",
		"MIGRATION.md",
		".changeset/pre/inbox.md",
		".changeset/failed-event-name.md",
		".migration/connections-final-names.md",
		"docs/decisions/0080-the-inbox.md",
	]) {
		await it(`permits it in ${file}`, () =>
			assert.deepEqual(findings(file, `Replay the ${former(" ")}.`), []));
	}
	await it("permits it in the glossary row that says to avoid it, and nowhere else on that page", () => {
		const page = "docs/contributor/practice-feedback-language.mdx";
		assert.deepEqual(findings(page, `| **Failed event** | An event. | ${former(" ")} |`), []);
		assert.equal(findings(page, `| **Webhook** | A ${former(" ")}. |  |`).length, 1);
	});
});

await describe("the former names of a part of an item", async () => {
	for (const [file, source] of [
		[
			"server/application/src/main/java/Reader.java",
			`row.get("${["discussion", "Part"].join("")}")`,
		],
		["docs/contributor/context.mdx", `The address names a \`${["shared", "Part"].join("")}\`.`],
	] satisfies [string, string][]) {
		await it(`rejects ${source}`, () =>
			assert.deepEqual(
				findings(file, source).map(({ rule }) => rule),
				["part-name"],
			));
	}
	await it("permits a part type", () =>
		assert.deepEqual(
			findings("docs/contributor/context.mdx", "The address names a `partType`."),
			[],
		));
});

void describe("file names", () => {
	void it("refuses a path that a checkout on Windows cannot hold", () => {
		for (const file of [
			"a:b.txt",
			"webapp/src/con.ts",
			"docs/NUL",
			"docs/end.",
			"docs/end /a.md",
		]) {
			assert.deepEqual(refusedOnWindows(["README.md", file]), [file], file);
		}
		for (const [first, second] of [
			["a/Name.ts", "a/name.ts"],
			["docs/Foo", "docs/foo/bar.md"],
			["docs/Foo/a.md", "docs/foo/b.md"],
		] as const) {
			assert.deepEqual(refusedOnWindows([first, second]), [second], second);
		}
		assert.deepEqual(
			refusedOnWindows(["docs/connection.md", "docs/com.md", ".github/a.yml", "docs/a.b/c"]),
			[],
		);
	});
});
