import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { copyFile, mkdir, mkdtemp, rm, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

const REPO_ROOT = path.resolve(import.meta.dirname, "..");

/** A tree with the gate and one presentational component in each checked place. */
async function sandbox() {
	const root = await mkdtemp(path.join(tmpdir(), "component-boundaries-"));
	await mkdir(path.join(root, "scripts/lib"), { recursive: true });
	for (const file of ["check-presentational-components.ts", "lib/env.ts"]) {
		await copyFile(path.join(REPO_ROOT, "scripts", file), path.join(root, "scripts", file));
	}
	for (const folder of [
		"domain",
		"site",
		"app/shell/sidebar",
		"app/shell/layout",
		"app/shell/command-palette",
		"app/shell/keyboard-shortcuts",
	]) {
		await mkdir(path.join(root, "webapp/src", folder), { recursive: true });
	}
	for (const tree of ["webapp", "extension"]) {
		const dir = path.join(root, tree, "src/components");
		await mkdir(dir, { recursive: true });
		await writeFile(path.join(dir, "Example.tsx"), "export function Example() { return null; }\n");
		await writeFile(path.join(dir, "Example.stories.tsx"), "export const Default = {};\n");
	}
	return {
		root,
		run: () =>
			spawnSync(process.execPath, ["scripts/check-presentational-components.ts"], {
				cwd: root,
				encoding: "utf8",
			}),
	};
}

await test("component boundaries reject extension IPC, aliased queries and network stories", async () => {
	const { root, run } = await sandbox();
	const component = path.join(root, "extension/src/components/Example.tsx");
	const story = path.join(root, "extension/src/components/Example.stories.tsx");
	try {
		assert.equal(run().status, 0, "presentational components need no network or browser");
		for (const source of [
			'import { ask } from "~/ui/rpc-client";\n',
			'import { browser } from "@wxt-dev/browser";\n',
			'import { getOwnDeliveredWorkFeedback } from "~/api/sdk.gen";\n',
			'import { useQuery as load } from "@tanstack/react-query";\n',
		]) {
			await writeFile(component, source);
			const result = run();
			assert.equal(result.status, 1, source);
			assert.match(result.stderr, /extension\/src\/components\/Example\.tsx/u);
		}
		const webappComponent = path.join(root, "webapp/src/components/Example.tsx");
		for (const source of [
			'import { authClient } from "@/runtime/auth/auth-client";\n',
			'import { resolveLegalContent } from "@/site/lib/resolve-legal-content";\n',
		]) {
			await writeFile(webappComponent, source);
			const result = run();
			assert.equal(result.status, 1, source);
			assert.match(result.stderr, /webapp\/src\/components\/Example\.tsx/u);
		}
		await writeFile(webappComponent, "export function Example() { return null; }\n");
		await writeFile(component, 'import type { WorkFeedback } from "~/shared/review-context";\n');
		assert.equal(run().status, 0, "types are props, not effects");
		const fetches = 'import { useQuery } from "@tanstack/react-query";\n';
		const area = path.join(root, "webapp/src/modules/accounts");
		for (const directory of ["account/read", "account/settings"]) {
			await mkdir(path.join(area, directory), { recursive: true });
		}
		const shared = path.join(root, "webapp/src/domain/Shared.tsx");
		await writeFile(shared, fetches);
		assert.equal(run().status, 1, "a domain view cannot fetch");
		await rm(shared);
		await writeFile(path.join(area, "account/use-sessions.ts"), fetches);
		await writeFile(path.join(area, "account/read/use-sessions.ts"), fetches);
		assert.equal(run().status, 0, "a module's hook fetches");
		await writeFile(path.join(area, "account/settings/Sessions.tsx"), fetches);
		const inArea = run();
		assert.equal(inArea.status, 1, "a module's component takes props");
		assert.match(
			inArea.stderr,
			/webapp\/src\/modules\/accounts\/account\/settings\/Sessions\.tsx/u,
		);
		assert.doesNotMatch(inArea.stderr, /use-sessions/u);
		await rm(area, { recursive: true });
		await writeFile(story, 'import { http } from "msw";\n');
		const mocked = run();
		assert.equal(mocked.status, 1);
		assert.match(mocked.stderr, /mocks the network in a story/u);
	} finally {
		await rm(root, { recursive: true, force: true });
	}
});

await test("a part reads through a hook or a container, and a view imports neither", async () => {
	const { root, run } = await sandbox();
	const fetches = 'import { useQuery } from "@tanstack/react-query";\n';
	const area = path.join(root, "webapp/src/modules/accounts");
	const part = path.join(area, "account");
	const view = path.join(part, "Sessions.tsx");
	const refused = (message: string, reason: RegExp) => {
		const result = run();
		assert.equal(result.status, 1, message);
		assert.match(result.stderr, reason, message);
	};
	try {
		await mkdir(path.join(part, "settings"), { recursive: true });
		await writeFile(path.join(part, "use-sessions.ts"), fetches);
		await writeFile(path.join(part, "settings/SessionsContainer.tsx"), fetches);
		assert.equal(run().status, 0, "a hook and a container of a part read");

		await writeFile(path.join(area, "SessionsContainer.tsx"), fetches);
		refused("a container lies in a part", /modules\/accounts\/SessionsContainer\.tsx/u);
		await rm(path.join(area, "SessionsContainer.tsx"));

		await writeFile(view, 'import { useLoaderData } from "@tanstack/react-router";\n');
		refused("a view does not read the loader of a route", /Sessions\.tsx — imports useLoaderData/u);

		await writeFile(view, 'import { SessionsContainer } from "./settings/SessionsContainer";\n');
		refused("a view does not import a container", /Sessions\.tsx — imports the container/u);

		await writeFile(view, 'import { useSessions } from "./use-sessions";\n');
		refused(
			"a view does not import a hook that reads",
			/Sessions\.tsx — imports \.\/use-sessions/u,
		);
		await writeFile(
			view,
			'import { useSessions } from "@/modules/accounts/account/use-sessions";\n',
		);
		refused("the alias names the same hook", /which reaches the network/u);

		await writeFile(
			path.join(part, "use-session-list.ts"),
			'import { useSessions } from "./use-sessions";\n',
		);
		await writeFile(view, 'import { useSessionList } from "./use-session-list";\n');
		refused(
			"a hook that calls a reading hook reads",
			/Sessions\.tsx — imports \.\/use-session-list/u,
		);

		const cache = path.join(part, "session-cache.ts");
		await writeFile(
			cache,
			'import { listSessionsOptions } from "@/api/@tanstack/react-query.gen";\n',
		);
		await writeFile(view, "export function Sessions() { return null; }\n");
		assert.equal(run().status, 0, "a cache module holds the options of a read");
		await writeFile(view, 'import { sessionsOptions } from "./session-cache";\n');
		refused("a view does not import a cache module", /Sessions\.tsx — imports \.\/session-cache/u);
		await writeFile(view, "export function Sessions() { return null; }\n");
		await writeFile(cache, `${fetches}const sessions = useQuery(options);\n`);
		refused("a cache module calls no query hook", /session-cache\.ts — a cache module calls/u);
		await rm(cache);

		await writeFile(path.join(part, "use-open-row.ts"), 'import { useState } from "react";\n');
		await writeFile(
			view,
			'import { useOpenRow } from "./use-open-row";\nimport type { Session } from "./use-sessions";\n',
		);
		assert.equal(run().status, 0, "a view uses a hook without a read, and the types of any hook");

		const story = path.join(part, "Sessions.stories.tsx");
		await writeFile(story, 'import { SessionsContainer } from "./settings/SessionsContainer";\n');
		refused(
			"a story does not import a container",
			/Sessions\.stories\.tsx — imports the container/u,
		);
		await writeFile(story, 'import { useSessions } from "./use-sessions";\n');
		refused("a story does not import a hook that reads", /Sessions\.stories\.tsx — imports/u);
		await rm(story);

		const hook = path.join(part, "use-session-scope.tsx");
		await writeFile(
			hook,
			"const [open] = useState<string>();\nreturn <SessionProvider value={open}>{children}</SessionProvider>;\n",
		);
		assert.equal(run().status, 0, "a hook returns a provider");
		await writeFile(hook, "return <div>{sessions.length}</div>;\n");
		refused("a hook renders nothing", /use-session-scope\.tsx — a hook renders <div>/u);
		await writeFile(hook, "return <>{sessions.length}</>;\n");
		refused("a fragment is an element too", /use-session-scope\.tsx — a hook renders <>/u);
	} finally {
		await rm(root, { recursive: true, force: true });
	}
});
