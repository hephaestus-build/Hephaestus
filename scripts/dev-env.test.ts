import assert from "node:assert/strict";
import { mkdir, mkdtemp, readdir, readFile, rm, stat, writeFile } from "node:fs/promises";
import { tmpdir } from "node:os";
import path from "node:path";
import { describe, test } from "node:test";

import {
	ensureComposeProject,
	ensureEnvFile,
	ensureGeneratedValues,
	ensurePorts,
	portsOf,
	renameVariables,
	resetLocalDatabase,
} from "./dev-env.ts";
import { readEnvFile } from "./lib/env.ts";

async function checkout(
	run: (paths: { envFile: string; dataDirectory: string; checkout: string }) => Promise<void>,
): Promise<void> {
	const directory = await mkdtemp(path.join(tmpdir(), "hephaestus-dev-env-"));
	try {
		await run({
			envFile: path.join(directory, ".env"),
			dataDirectory: path.join(directory, "postgres-data"),
			checkout: directory,
		});
	} finally {
		await rm(directory, { recursive: true, force: true });
	}
}

const keyNames = [
	"HEPHAESTUS_SECURITY_ENCRYPTION_KEY",
	"HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY",
] as const;

await describe("the settings file of a checkout", async () => {
	await test("a checkout without one gets a copy of the template that only its owner reads", async () => {
		await checkout(async ({ envFile, checkout: directory }) => {
			const template = path.join(directory, ".env.example");
			await writeFile(template, "# comment\nGITHUB_OAUTH_CLIENT_ID=\n");
			assert.equal(await ensureEnvFile({ envFile, template }), true);
			assert.equal(await readFile(envFile, "utf8"), "# comment\nGITHUB_OAUTH_CLIENT_ID=\n");
			if (process.platform !== "win32") {
				const { mode } = await stat(envFile);
				assert.equal(mode.toString(8).slice(-2), "00");
			}
		});
	});

	await test("an existing file is never replaced by the template", async () => {
		await checkout(async ({ envFile, checkout: directory }) => {
			const template = path.join(directory, ".env.example");
			await writeFile(template, "GITHUB_OAUTH_CLIENT_ID=\n");
			await writeFile(envFile, "GITHUB_OAUTH_CLIENT_ID=mine\nPOSTGRES_PASSWORD=chosen\n");
			assert.equal(await ensureEnvFile({ envFile, template }), false);
			assert.equal(
				await readFile(envFile, "utf8"),
				"GITHUB_OAUTH_CLIENT_ID=mine\nPOSTGRES_PASSWORD=chosen\n",
			);
		});
	});

	await test("a variable with an old name moves to its new name as it was written, once", async () => {
		await checkout(async ({ envFile }) => {
			await writeFile(
				envFile,
				'# app\nGH_APP_ID=1\nGH_APP_ID="12 # 3"\nGITHUB_APP_ID=\nWEBHOOK_SECRET=same\nGITHUB_WEBHOOK_SECRET=same\nSLACK_CLIENT_ID=\nGH_AUTH_TOKEN=\n',
			);
			assert.deepEqual(await renameVariables(envFile), ["GITHUB_APP_ID"]);
			const renamed =
				'# app\nGITHUB_APP_ID="12 # 3"\nGITHUB_WEBHOOK_SECRET=same\nSLACK_CLIENT_ID=\n';
			assert.equal(await readFile(envFile, "utf8"), renamed);
			assert.deepEqual(await renameVariables(envFile), []);
			assert.equal(await readFile(envFile, "utf8"), renamed);
		});
	});

	await test("two different values for one variable stop the rename and show no value", async () => {
		await checkout(async ({ envFile }) => {
			const before = "GH_APP_ID=1\nWEBHOOK_SECRET=first\nGITHUB_WEBHOOK_SECRET=second\n";
			await writeFile(envFile, before);
			await assert.rejects(renameVariables(envFile), (error: Error) => {
				assert.match(error.message, /WEBHOOK_SECRET and its new name GITHUB_WEBHOOK_SECRET/u);
				assert.doesNotMatch(error.message, /first|second/u);
				return true;
			});
			assert.equal(await readFile(envFile, "utf8"), before);
		});
	});

	await test("the template's blank lines receive the generated values, and a second run changes nothing", async () => {
		await checkout(async (paths) => {
			const template = path.join(paths.checkout, ".env.example");
			await writeFile(
				template,
				"# keys\nHEPHAESTUS_SECURITY_ENCRYPTION_KEY=\nHEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY=\n",
			);
			await ensureEnvFile({ envFile: paths.envFile, template });
			await ensureGeneratedValues({ ...paths, environment: {} });
			const first = await readFile(paths.envFile, "utf8");
			assert.equal(first.match(/^HEPHAESTUS_SECURITY_ENCRYPTION_KEY=/gmu)?.length, 1);
			assert.deepEqual(await ensureGeneratedValues({ ...paths, environment: {} }), []);
			assert.equal(await readFile(paths.envFile, "utf8"), first);
		});
	});
});

await describe("the generated values of a checkout", async () => {
	await test("a new checkout gets a password, both keys and its two secrets, and keeps its other settings", async () => {
		await checkout(async (paths) => {
			await writeFile(paths.envFile, "POSTGRES_PORT=15432");
			assert.deepEqual(await ensureGeneratedValues({ ...paths, environment: {} }), [
				"POSTGRES_PASSWORD",
				"SPRING_LIQUIBASE_PASSWORD",
				"SPRING_DATASOURCE_PASSWORD",
				...keyNames,
				"GITHUB_WEBHOOK_SECRET",
				"HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY",
			]);
			const values = await readEnvFile(paths.envFile);
			assert.match(values.POSTGRES_PASSWORD ?? "", /^[0-9a-f]{48}$/u);
			assert.match(values.SPRING_LIQUIBASE_PASSWORD ?? "", /^[0-9a-f]{48}$/u);
			assert.match(values.SPRING_DATASOURCE_PASSWORD ?? "", /^[0-9a-f]{48}$/u);
			assert.notEqual(values.SPRING_LIQUIBASE_PASSWORD, values.SPRING_DATASOURCE_PASSWORD);
			for (const key of keyNames) {
				assert.equal(Buffer.byteLength(values[key] ?? "", "utf8"), 32);
			}
			assert.notEqual(
				values.HEPHAESTUS_SECURITY_ENCRYPTION_KEY,
				values.HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY,
			);
			assert.match(values.GITHUB_WEBHOOK_SECRET ?? "", /^[0-9a-f]{64}$/u);
			assert.match(values.HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY ?? "", /^[0-9a-f]{64}$/u);
			assert.equal(values.POSTGRES_PORT, "15432");
		});
	});

	await test("a key repeated with a blank last line keeps the developer's line and gets set once", async () => {
		await checkout(async (paths) => {
			await writeFile(
				paths.envFile,
				"GITHUB_WEBHOOK_SECRET=mine\nPOSTGRES_PASSWORD=chosen\nGITHUB_WEBHOOK_SECRET=\n",
				{ mode: 0o644 },
			);
			await ensureGeneratedValues({ ...paths, environment: {} });
			const first = await readFile(paths.envFile, "utf8");
			assert.match(
				first,
				/^GITHUB_WEBHOOK_SECRET=mine\nPOSTGRES_PASSWORD=chosen\nGITHUB_WEBHOOK_SECRET=[0-9a-f]{64}\n/u,
			);
			assert.deepEqual(await ensureGeneratedValues({ ...paths, environment: {} }), []);
			assert.equal(await readFile(paths.envFile, "utf8"), first);
			if (process.platform !== "win32") {
				const { mode } = await stat(paths.envFile);
				assert.equal(mode.toString(8).slice(-2), "00");
			}
		});
	});

	await test("a write replaces the file whole and leaves no draft behind", async () => {
		await checkout(async (paths) => {
			await writeFile(paths.envFile, "POSTGRES_PORT=15432\n");
			await ensureGeneratedValues({ ...paths, environment: {} });
			assert.deepEqual(await readdir(path.dirname(paths.envFile)), [path.basename(paths.envFile)]);
			const values = await readEnvFile(paths.envFile);
			assert.equal(values.POSTGRES_PORT, "15432");
		});
	});

	await test("values that are set stay, and a second run changes nothing", async () => {
		await checkout(async (paths) => {
			await ensureGeneratedValues({ ...paths, environment: {} });
			const first = await readFile(paths.envFile, "utf8");
			assert.deepEqual(await ensureGeneratedValues({ ...paths, environment: {} }), []);
			assert.equal(await readFile(paths.envFile, "utf8"), first);
		});
	});

	await test("values in the environment are left alone", async () => {
		await checkout(async (paths) => {
			const environment = {
				POSTGRES_PASSWORD: "from-shell",
				SPRING_LIQUIBASE_PASSWORD: "owner-from-shell",
				SPRING_DATASOURCE_PASSWORD: "app-from-shell",
				HEPHAESTUS_SECURITY_ENCRYPTION_KEY: "from-shell",
				HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY: "from-shell",
				GITHUB_WEBHOOK_SECRET: "from-shell",
				HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY: "from-shell",
			};
			assert.deepEqual(await ensureGeneratedValues({ ...paths, environment }), []);
			await assert.rejects(readFile(paths.envFile, "utf8"));
		});
	});

	await test("existing data without a configured password refuses without changing the file", async () => {
		await checkout(async (paths) => {
			await mkdir(paths.dataDirectory);
			await writeFile(path.join(paths.dataDirectory, "PG_VERSION"), "18");
			await writeFile(paths.envFile, "POSTGRES_PORT=15432\n");
			await assert.rejects(
				ensureGeneratedValues({ ...paths, environment: {} }),
				/Set its password in server\/\.env, or run `vp run dev:reset`/u,
			);
			assert.equal(await readFile(paths.envFile, "utf8"), "POSTGRES_PORT=15432\n");
		});
	});

	await test("existing data without its keys refuses without changing the file", async () => {
		await checkout(async (paths) => {
			await mkdir(paths.dataDirectory);
			await writeFile(path.join(paths.dataDirectory, "PG_VERSION"), "18");
			const before = "POSTGRES_PORT=15432\nPOSTGRES_PASSWORD=chosen\n";
			await writeFile(paths.envFile, before);
			await assert.rejects(
				ensureGeneratedValues({ ...paths, environment: {} }),
				/no HEPHAESTUS_SECURITY_ENCRYPTION_KEY or HEPHAESTUS_SECURITY_CREDENTIAL_ENCRYPTION_KEY\. Set the key that sealed its values in server\/\.env, or run `vp run dev:reset`/u,
			);
			assert.equal(await readFile(paths.envFile, "utf8"), before);
		});
	});

	await test("existing data with its keys gets separate database role passwords and missing secrets", async () => {
		await checkout(async (paths) => {
			await mkdir(paths.dataDirectory);
			await writeFile(path.join(paths.dataDirectory, "PG_VERSION"), "18");
			await writeFile(
				paths.envFile,
				`POSTGRES_PORT=15432\nPOSTGRES_PASSWORD=chosen\n${keyNames.map((key) => `${key}=${"k".repeat(32)}`).join("\n")}\n`,
			);
			assert.deepEqual(await ensureGeneratedValues({ ...paths, environment: {} }), [
				"SPRING_LIQUIBASE_PASSWORD",
				"SPRING_DATASOURCE_PASSWORD",
				"GITHUB_WEBHOOK_SECRET",
				"HEPHAESTUS_CONNECTIONS_OAUTH_STATE_KEY",
			]);
			const values = await readEnvFile(paths.envFile);
			assert.equal(values.POSTGRES_PASSWORD, "chosen");
			for (const key of keyNames) {
				assert.equal(values[key], "k".repeat(32));
			}
		});
	});
});

await describe("the Compose project of a checkout", async () => {
	await test("each new checkout gets its own name, and a second run keeps it", async () => {
		const names: string[] = [];
		for (let index = 0; index < 2; index += 1) {
			await checkout(async (paths) => {
				await writeFile(paths.envFile, "POSTGRES_PORT=15432\n");
				const name = await ensureComposeProject({ ...paths, environment: {} });
				assert.match(name, /^hephaestus-hephaestus-dev-env-[a-z0-9_-]+-[0-9a-f]{8}$/u);
				assert.equal(await ensureComposeProject({ ...paths, environment: {} }), name);
				const values = await readEnvFile(paths.envFile);
				assert.equal(values.COMPOSE_PROJECT_NAME, name);
				assert.equal(values.POSTGRES_PORT, "15432");
				names.push(name);
			});
		}
		assert.notEqual(names[0], names[1]);
	});

	await test("existing data without a configured project refuses without creating a file", async () => {
		await checkout(async (paths) => {
			await mkdir(paths.dataDirectory);
			await writeFile(path.join(paths.dataDirectory, "PG_VERSION"), "18");
			await assert.rejects(
				ensureComposeProject({ ...paths, environment: {} }),
				/Set its project name in server\/\.env/u,
			);
			await assert.rejects(readFile(paths.envFile, "utf8"));
		});
	});

	await test("a name from the file or the shell wins and is not written", async () => {
		await checkout(async (paths) => {
			await mkdir(paths.dataDirectory);
			await writeFile(path.join(paths.dataDirectory, "PG_VERSION"), "18");
			await writeFile(paths.envFile, "COMPOSE_PROJECT_NAME=mine\n");
			assert.equal(await ensureComposeProject({ ...paths, environment: {} }), "mine");
			await writeFile(paths.envFile, "");
			const environment = { COMPOSE_PROJECT_NAME: "shell" };
			assert.equal(await ensureComposeProject({ ...paths, environment }), "shell");
			assert.equal(await readFile(paths.envFile, "utf8"), "");
		});
	});
});

const asFile = (ports: Record<string, number>) =>
	Object.fromEntries(Object.entries(ports).map(([name, port]) => [name, String(port)]));

await describe("the host ports of a worktree", async () => {
	const defaults = {
		POSTGRES_PORT: 5432,
		SERVER_PORT: 8080,
		HEPHAESTUS_RUNTIME_PORT: 8081,
		MAILPIT_SMTP_PORT: 1025,
		MAILPIT_UI_PORT: 8025,
		WEBAPP_PORT: 4200,
		MANAGEMENT_PORT: 9090,
	};
	const shifted = (sets: number) =>
		Object.fromEntries(Object.entries(defaults).map(([name, port]) => [name, port + 10 * sets]));

	await test("the first worktree gets the defaults, written so that other worktrees see them", async () => {
		await checkout(async ({ envFile }) => {
			assert.deepEqual(
				await ensurePorts({ envFile, others: [], created: true, environment: {} }),
				defaults,
			);
			const values = await readEnvFile(envFile);
			assert.equal(values.WEBAPP_PORT, "4200");
		});
	});

	await test("worktrees created one after another get sets that share no port, and keep them", async () => {
		const files: Record<string, string>[] = [];
		for (let index = 0; index < 3; index += 1) {
			await checkout(async ({ envFile }) => {
				const environment = {};
				assert.deepEqual(
					await ensurePorts({ envFile, others: files, created: true, environment }),
					shifted(index),
				);
				const first = await readFile(envFile, "utf8");
				assert.deepEqual(
					await ensurePorts({ envFile, others: [], created: false, environment }),
					{},
				);
				assert.equal(await readFile(envFile, "utf8"), first);
				files.push(await readEnvFile(envFile));
			});
		}
		const all = files.flatMap((file) => [...portsOf(file)]);
		assert.equal(new Set(all).size, all.length);
	});

	await test("a new worktree avoids an older one that never wrote ports, which runs on the defaults", async () => {
		await checkout(async ({ envFile }) => {
			const older = { COMPOSE_PROJECT_NAME: "older" };
			assert.deepEqual(
				await ensurePorts({ envFile, others: [older], created: true, environment: {} }),
				shifted(1),
			);
		});
	});

	await test("an older worktree keeps the defaults unless another worktree wrote them", async () => {
		await checkout(async ({ envFile }) => {
			await writeFile(envFile, "COMPOSE_PROJECT_NAME=mine\n");
			const older = { COMPOSE_PROJECT_NAME: "older" };
			assert.deepEqual(
				await ensurePorts({ envFile, others: [older], created: false, environment: {} }),
				defaults,
			);
		});
		await checkout(async ({ envFile }) => {
			await writeFile(envFile, "COMPOSE_PROJECT_NAME=mine\n");
			assert.deepEqual(
				await ensurePorts({
					envFile,
					others: [asFile(defaults)],
					created: false,
					environment: {},
				}),
				shifted(1),
			);
		});
	});

	await test("a free set below a taken one is reused", async () => {
		await checkout(async ({ envFile }) => {
			assert.deepEqual(
				await ensurePorts({
					envFile,
					others: [asFile(shifted(1))],
					created: true,
					environment: {},
				}),
				defaults,
			);
		});
	});

	await test("no port of one set equals a port of another, the management port included", () => {
		const all = Array.from({ length: 100 }, (_, set) => [...portsOf(asFile(shifted(set)))]).flat();
		assert.equal(new Set(all).size, all.length);
	});

	await test("a file that the old guide set up by hand gets the ports it lacks, clear of other worktrees", async () => {
		await checkout(async ({ envFile }) => {
			await writeFile(envFile, "SERVER_PORT=8090\nHEPHAESTUS_RUNTIME_PORT=8091\n");
			assert.deepEqual(
				await ensurePorts({
					envFile,
					others: [asFile(defaults)],
					created: false,
					environment: {},
				}),
				{
					POSTGRES_PORT: 5442,
					MAILPIT_SMTP_PORT: 1035,
					MAILPIT_UI_PORT: 8035,
					WEBAPP_PORT: 4210,
					MANAGEMENT_PORT: 9100,
				},
			);
			const values = await readEnvFile(envFile);
			assert.equal(values.SERVER_PORT, "8090");
			assert.equal(values.HEPHAESTUS_RUNTIME_PORT, "8091");
		});
	});

	await test("an older main checkout keeps the defaults beside a worktree that the old guide set up, in either order", async () => {
		const handSet = "SERVER_PORT=8090\nHEPHAESTUS_RUNTIME_PORT=8091\n";
		// The hand-set worktree runs first, then the main checkout.
		await checkout(async ({ envFile: worktree }) => {
			await writeFile(worktree, handSet);
			await ensurePorts({ envFile: worktree, others: [{}], created: false, environment: {} });
			const worktreeFile = await readEnvFile(worktree);
			assert.equal(worktreeFile.POSTGRES_PORT, "5442");
			await checkout(async ({ envFile: main }) => {
				await writeFile(main, "COMPOSE_PROJECT_NAME=main\n");
				assert.deepEqual(
					await ensurePorts({
						envFile: main,
						others: [worktreeFile],
						created: false,
						environment: {},
					}),
					defaults,
				);
			});
		});
		// The main checkout runs first, then the hand-set worktree.
		await checkout(async ({ envFile: main }) => {
			await writeFile(main, "COMPOSE_PROJECT_NAME=main\n");
			assert.deepEqual(
				await ensurePorts({
					envFile: main,
					others: [{ SERVER_PORT: "8090", HEPHAESTUS_RUNTIME_PORT: "8091" }],
					created: false,
					environment: {},
				}),
				defaults,
			);
		});
	});

	await test("a generated port never repeats a port this checkout already set", async () => {
		await checkout(async ({ envFile }) => {
			await writeFile(envFile, "SERVER_PORT=4200\n");
			const written = await ensurePorts({ envFile, others: [], created: false, environment: {} });
			assert.equal(written.WEBAPP_PORT, 4210);
			assert.ok(!Object.values(written).includes(4200));
		});
	});

	await test("the management port follows a server port the developer set", async () => {
		await checkout(async ({ envFile }) => {
			await writeFile(envFile, "SERVER_PORT=18080\n");
			const written = await ensurePorts({ envFile, others: [], created: false, environment: {} });
			assert.equal(written.MANAGEMENT_PORT, 19_090);
			assert.equal(written.SERVER_PORT, undefined);
		});
	});

	await test("a port that the developer set and another worktree also uses does not block the others", async () => {
		await checkout(async ({ envFile }) => {
			await writeFile(envFile, "POSTGRES_PORT=55432\n");
			const { POSTGRES_PORT: _kept, ...rest } = shifted(1);
			assert.deepEqual(
				await ensurePorts({
					envFile,
					others: [{ POSTGRES_PORT: "55432" }],
					created: true,
					environment: {},
				}),
				rest,
			);
		});
	});

	await test("ports in the shell win and nothing is written", async () => {
		await checkout(async ({ envFile }) => {
			assert.deepEqual(
				await ensurePorts({
					envFile,
					others: [],
					created: true,
					environment: asFile(defaults),
				}),
				{},
			);
			await assert.rejects(readFile(envFile, "utf8"));
		});
	});
});

await describe("resetting the local database", async () => {
	await test("a database without a project name is refused and kept, because the default project is shared", async () => {
		await checkout(async (paths) => {
			await mkdir(paths.dataDirectory);
			await writeFile(path.join(paths.dataDirectory, "PG_VERSION"), "18");
			await writeFile(paths.envFile, "SERVER_PORT=8090\n");
			const calls: string[][] = [];
			await assert.rejects(
				resetLocalDatabase({
					...paths,
					environment: {},
					compose: async (args) => {
						calls.push(args);
					},
				}),
				/COMPOSE_PROJECT_NAME/u,
			);
			assert.deepEqual(calls, []);
			const kept = await stat(paths.dataDirectory);
			assert.ok(kept.isDirectory());
		});
	});

	await test("a database without a password stops under its project and is removed", async () => {
		await checkout(async (paths) => {
			await mkdir(paths.dataDirectory);
			await writeFile(path.join(paths.dataDirectory, "PG_VERSION"), "18");
			await writeFile(paths.envFile, "COMPOSE_PROJECT_NAME=mine\n");
			const envs: Record<string, string>[] = [];
			await resetLocalDatabase({
				...paths,
				environment: {},
				compose: async (_args, env) => {
					envs.push(env);
				},
			});
			assert.deepEqual(envs, [
				{ COMPOSE_PROJECT_NAME: "mine", POSTGRES_PASSWORD: "unused-when-stopping" },
			]);
			await assert.rejects(stat(paths.dataDirectory));
		});
	});

	await test("a configured project and password are the ones that stop the containers", async () => {
		await checkout(async (paths) => {
			await writeFile(paths.envFile, "COMPOSE_PROJECT_NAME=mine\nPOSTGRES_PASSWORD=chosen\n");
			const envs: Record<string, string>[] = [];
			await resetLocalDatabase({
				...paths,
				environment: {},
				compose: async (_args, env) => {
					envs.push(env);
				},
			});
			assert.deepEqual(envs, [{ COMPOSE_PROJECT_NAME: "mine", POSTGRES_PASSWORD: "chosen" }]);
		});
	});
});
