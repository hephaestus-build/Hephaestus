import assert from "node:assert/strict";
import { ChildProcess, execFileSync } from "node:child_process";
import {
	chmodSync,
	existsSync,
	lstatSync,
	mkdirSync,
	mkdtempSync,
	readFileSync,
	rmSync,
	statSync,
	symlinkSync,
	writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import path from "node:path";
import { test } from "node:test";

import {
	ContextFolder,
	type FolderServer,
	type LoadedArchive,
} from "../../../main/resources/agent/context-folder.ts";
import type { SandboxRefusal } from "../../../main/resources/agent/conversation-host-protocol.ts";
import { archiveOf, tarOf } from "./turn-worker.ts";

/** The permission bits of a mode. */
function permissions(file: string): string {
	return (statSync(file).mode % 0o1000).toString(8);
}

function loaded(
	files: Readonly<Record<string, string>>,
	overrides: Partial<LoadedArchive> = {},
): LoadedArchive {
	return {
		ok: true,
		path: "repos/github.com/acme/api",
		resolved: { ref: "main", sha: "7044a8a0c0ffee0c0ffee0c0ffee0c0ffee0c0ff", cite: "@7044a8a" },
		note: "Loaded the default branch of acme/api.",
		summary: [],
		archive: archiveOf(tarOf(files)),
		cancel: async () => undefined,
		...overrides,
	};
}

function server(
	documents: Readonly<Record<string, string>>,
	load: (path: string) => Promise<LoadedArchive | SandboxRefusal> = async () =>
		loaded({ "README.md": "api\n" }),
): FolderServer & { documentsAsked: number } {
	const answer = {
		documentsAsked: 0,
		documents: async () => {
			answer.documentsAsked += 1;
			return tarOf(documents);
		},
		document: async () => null,
		load: async (requested: string) => load(requested),
	};
	return answer;
}

function folderIn(fake: FolderServer): { folder: ContextFolder; root: string; close: () => void } {
	const root = mkdtempSync(path.join(tmpdir(), "context-folder-"));
	return {
		folder: new ContextFolder(root, fake),
		root,
		close: () => {
			execFileSync("chmod", ["-R", "u+w", root]);
			rmSync(root, { recursive: true, force: true });
		},
	};
}

const DOCUMENTS = {
	"INDEX.md": "# Index\n",
	"FIELDS.md": "# Fields\n",
	"inputs/context/a.json": "{}\n",
};
const { signal } = new AbortController();

await test(
	"context summary handles a second denied stop after its timeout",
	{ timeout: 15_000 },
	async (context) => {
		const turn = new AbortController();
		const handled = Promise.withResolvers<undefined>();
		let denied = 0;
		// oxlint-disable-next-line typescript/unbound-method -- forward calls with their original receiver
		const realKill = ChildProcess.prototype.kill;
		context.mock.method(
			ChildProcess.prototype,
			"kill",
			function (this: ChildProcess, stopSignal?: NodeJS.Signals | number) {
				if (this.spawnfile !== process.execPath) {
					return realKill.call(this, stopSignal);
				}
				denied += 1;
				try {
					this.emit(
						"error",
						Object.assign(new Error("kill EPERM"), { code: "EPERM", syscall: "kill" }),
					);
				} finally {
					if (denied === 1) {
						queueMicrotask(() => turn.abort());
					} else {
						realKill.call(this, "SIGKILL");
						handled.resolve(undefined);
					}
				}
				return false;
			},
		);
		const { folder, close } = folderIn(
			server(DOCUMENTS, async () =>
				loaded(
					{ "README.md": "api\n" },
					{
						summary: [process.execPath, "-e", "setTimeout(() => {}, 20000)"],
					},
				),
			),
		);
		try {
			const result = await folder.load({ path: "repos/github.com/acme/api" }, turn.signal);
			assert.ok(result.ok);
			assert.equal(result.note, "Loaded the default branch of acme/api.");
			await handled.promise;
			assert.equal(denied, 2);
		} finally {
			close();
		}
	},
);

await test("a turn's folder holds its documents once, and an earlier turn's files are gone", async () => {
	const fake = server(DOCUMENTS);
	const { folder, root, close } = folderIn(fake);
	try {
		mkdirSync(path.join(root, "repos/old"), { recursive: true });
		writeFileSync(path.join(root, "repos/old/stale.txt"), "from an earlier turn");
		writeFileSync(path.join(root, "notes.txt"), "scratch from an earlier turn");

		assert.equal(await folder.prepare(signal), undefined);
		assert.equal(await folder.prepare(signal), undefined);

		assert.equal(fake.documentsAsked, 1, "the documents are fetched once for the turn");
		assert.equal(readFileSync(path.join(root, "INDEX.md"), "utf8"), "# Index\n");
		assert.equal(readFileSync(path.join(root, "inputs/context/a.json"), "utf8"), "{}\n");
		assert.throws(() => statSync(path.join(root, "repos/old")), { code: "ENOENT" });
		assert.throws(() => statSync(path.join(root, "notes.txt")), { code: "ENOENT" });
	} finally {
		close();
	}
});

await test("a folder whose documents cannot be fetched refuses once, and the next tool tries again", async () => {
	let fail = true;
	const fake: FolderServer = {
		documents: async () => {
			if (fail) {
				fail = false;
				throw new Error("the worker did not answer");
			}
			return tarOf(DOCUMENTS);
		},
		document: async () => null,
		load: async () => loaded({}),
	};
	const { folder, root, close } = folderIn(fake);
	try {
		assert.deepEqual(await folder.prepare(signal), {
			ok: false,
			error: "UNAVAILABLE",
			detail: "The context folder could not be prepared. Try again once.",
		});
		assert.equal(await folder.prepare(signal), undefined);
		assert.equal(readFileSync(path.join(root, "FIELDS.md"), "utf8"), "# Fields\n");
	} finally {
		close();
	}
});

await test("a load is extracted read-only under its path, summarized there, and replaced by a second load", async () => {
	let version = 1;
	const fake = server(DOCUMENTS, async () =>
		loaded(
			{ "README.md": `version ${version}\n`, [`only-in-${version}.txt`]: "x" },
			{ summary: ["sh", "-c", String.raw`ls | LC_ALL=C sort | tr '\n' ' '`] },
		),
	);
	const { folder, root, close } = folderIn(fake);
	try {
		const first = await folder.load({ path: "repos/github.com/acme/api" }, signal);
		assert.ok(first.ok);
		assert.equal(first.note, "Loaded the default branch of acme/api.\nREADME.md only-in-1.txt");
		const dir = path.join(root, "repos/github.com/acme/api");
		assert.equal(readFileSync(path.join(dir, "README.md"), "utf8"), "version 1\n");
		// oxlint-disable-next-line no-bitwise -- a file mode is a bit set
		assert.equal(statSync(path.join(dir, "README.md")).mode & 0o222, 0, "no write bit");

		version = 2;
		const second = await folder.load({ path: "repos/github.com/acme/api" }, signal);
		assert.ok(second.ok);
		assert.equal(readFileSync(path.join(dir, "README.md"), "utf8"), "version 2\n");
		assert.throws(() => statSync(path.join(dir, "only-in-1.txt")), { code: "ENOENT" });
	} finally {
		close();
	}
});

await test("a load whose archive did not arrive whole is refused and leaves nothing", async () => {
	const bytes = tarOf({ "README.md": "api\n" });
	const fake = server(DOCUMENTS, async () =>
		loaded({}, { archive: archiveOf(bytes, "0".repeat(64)) }),
	);
	const { folder, root, close } = folderIn(fake);
	try {
		assert.deepEqual(await folder.load({ path: "repos/github.com/acme/api" }, signal), {
			ok: false,
			error: "UNAVAILABLE",
			detail: "The context folder could not be prepared. Try again once.",
		});
		assert.throws(() => statSync(path.join(root, "repos/github.com/acme/api/README.md")), {
			code: "ENOENT",
		});
	} finally {
		close();
	}
});

await test("a load path that leaves the folder is refused before anything is written, and its archive released", async () => {
	let released = false;
	const fake = server(DOCUMENTS, async () =>
		loaded(
			{ "x.txt": "x" },
			{
				path: "../outside",
				cancel: async () => {
					released = true;
				},
			},
		),
	);
	const { folder, root, close } = folderIn(fake);
	try {
		const answer = await folder.load({ path: "repos/../../outside" }, signal);
		assert.equal(answer.ok, false);
		assert.ok(released);
		assert.throws(() => statSync(path.join(path.dirname(root), "outside")), { code: "ENOENT" });
	} finally {
		close();
	}
});

await test("a refused load is the server's answer, and the folder is still prepared", async () => {
	const refused: SandboxRefusal = {
		ok: false,
		error: "NOT_VISIBLE",
		detail: "You cannot read that repository.",
	};
	const fake = server(DOCUMENTS, async () => refused);
	const { folder, root, close } = folderIn(fake);
	try {
		assert.deepEqual(await folder.load({ path: "repos/github.com/acme/secret" }, signal), refused);
		assert.equal(readFileSync(path.join(root, "INDEX.md"), "utf8"), "# Index\n");
	} finally {
		close();
	}
});

await test("indexed item documents are staged whole and later reads use the local file", async () => {
	const asked: string[] = [];
	const bytes = Buffer.from('{"title":"The complete item"}\n');
	const fake: FolderServer = {
		...server(DOCUMENTS),
		document: async (requested) => {
			asked.push(requested);
			return bytes;
		},
	};
	const { folder, root, close } = folderIn(fake);
	try {
		await folder.prepare(signal);
		const item = "inputs/context/scm/item.json";
		await Promise.all([folder.document(item, signal), folder.document(item, signal)]);
		assert.deepEqual(readFileSync(path.join(root, item)), bytes);
		// oxlint-disable-next-line no-bitwise -- a file mode is a bit set
		assert.equal(statSync(path.join(root, item)).mode & 0o222, 0);
		const fetches = asked.length;
		await folder.document(item, signal);
		await folder.document("../outside.json", signal);
		await folder.document("repos/source.json", signal);
		assert.equal(asked.length, fetches);
		assert.ok(asked.every((requested) => requested === item));
	} finally {
		close();
	}
});

await test("an item the server cannot supply remains absent", async () => {
	const { folder, root, close } = folderIn(server(DOCUMENTS));
	try {
		await folder.prepare(signal);
		await folder.document("inputs/context/missing.json", signal);
		assert.throws(() => statSync(path.join(root, "inputs/context/missing.json")), {
			code: "ENOENT",
		});
	} finally {
		close();
	}
});

await test("a link in a loaded repository changes no mode outside the context folder", async () => {
	const outside = mkdtempSync(path.join(tmpdir(), "context-folder-outside-"));
	const source = mkdtempSync(path.join(tmpdir(), "context-folder-link-"));
	try {
		mkdirSync(path.join(outside, "kept"), { mode: 0o700 });
		writeFileSync(path.join(outside, "kept", "notes.txt"), "mine\n", { mode: 0o600 });
		chmodSync(outside, 0o500);
		writeFileSync(path.join(source, "README.md"), "api\n");
		symlinkSync(outside, path.join(source, "elsewhere"));
		const archive = execFileSync("tar", ["-c", "-f", "-", "-C", source, "README.md", "elsewhere"]);
		const { folder, root, close } = folderIn(
			server(DOCUMENTS, async () => loaded({}, { archive: archiveOf(archive) })),
		);
		try {
			// The first load makes the tree read-only; the second makes it writable again before it goes.
			for (let load = 0; load < 2; load += 1) {
				const result = await folder.load({ path: "repos/github.com/acme/api" }, signal);
				assert.ok(result.ok);
			}
			const repository = path.join(root, "repos/github.com/acme/api");
			assert.ok(lstatSync(path.join(repository, "elsewhere")).isSymbolicLink());
			assert.equal(permissions(path.join(repository, "README.md")), "444");
			assert.equal(permissions(outside), "500");
			assert.equal(permissions(path.join(outside, "kept")), "700");
			assert.equal(permissions(path.join(outside, "kept", "notes.txt")), "600");
		} finally {
			close();
		}
	} finally {
		// A failed run can leave both read-only.
		chmodSync(outside, 0o700);
		chmodSync(path.join(outside, "kept"), 0o700);
		rmSync(outside, { recursive: true, force: true });
		rmSync(source, { recursive: true, force: true });
	}
});

await test("a load replaces a link at its path and extracts nothing through it", async () => {
	const outside = mkdtempSync(path.join(tmpdir(), "context-folder-outside-"));
	try {
		const { folder, root, close } = folderIn(
			server(DOCUMENTS, async (requested) => loaded({ "README.md": "api\n" }, { path: requested })),
		);
		try {
			const first = await folder.load({ path: "repos/github.com/acme/api" }, signal);
			assert.ok(first.ok);
			const web = path.join(root, "repos/github.com/acme/web");
			symlinkSync(outside, web);

			const second = await folder.load({ path: "repos/github.com/acme/web" }, signal);
			assert.ok(second.ok);

			assert.equal(lstatSync(web).isDirectory(), true);
			assert.equal(readFileSync(path.join(web, "README.md"), "utf8"), "api\n");
			assert.equal(existsSync(path.join(outside, "README.md")), false);
			assert.equal(permissions(outside), "700");
		} finally {
			close();
		}
	} finally {
		rmSync(outside, { recursive: true, force: true });
	}
});

await test("a load through a link among its parent folders is refused and changes nothing outside", async () => {
	const outside = mkdtempSync(path.join(tmpdir(), "context-folder-outside-"));
	try {
		mkdirSync(path.join(outside, "api"));
		writeFileSync(path.join(outside, "api", "notes.txt"), "mine\n");
		const { folder, root, close } = folderIn(
			server(DOCUMENTS, async (requested) => loaded({ "README.md": "api\n" }, { path: requested })),
		);
		try {
			const first = await folder.load({ path: "repos/github.com/other/web" }, signal);
			assert.ok(first.ok);
			symlinkSync(outside, path.join(root, "repos/github.com/acme"));

			const linked = await folder.load({ path: "repos/github.com/acme/api" }, signal);

			assert.equal(linked.ok, false);
			assert.equal(readFileSync(path.join(outside, "api", "notes.txt"), "utf8"), "mine\n");
			assert.equal(existsSync(path.join(outside, "api", "README.md")), false);
		} finally {
			close();
		}
	} finally {
		rmSync(outside, { recursive: true, force: true });
	}
});

await test("a context folder that a link replaced is not emptied through the link, and no load goes through it", async () => {
	const outside = mkdtempSync(path.join(tmpdir(), "context-folder-outside-"));
	try {
		writeFileSync(path.join(outside, "notes.txt"), "mine\n");
		const { folder, root, close } = folderIn(
			server(DOCUMENTS, async (requested) => loaded({ "README.md": "api\n" }, { path: requested })),
		);
		try {
			// Before the first preparation.
			rmSync(root, { recursive: true });
			symlinkSync(outside, root);
			const first = await folder.load({ path: "repos/github.com/acme/api" }, signal);
			assert.ok(first.ok);
			assert.equal(lstatSync(root).isDirectory(), true);
			assert.equal(readFileSync(path.join(outside, "notes.txt"), "utf8"), "mine\n");

			// After it.
			execFileSync("chmod", ["-R", "u+w", root]);
			rmSync(root, { recursive: true });
			symlinkSync(outside, root);
			const second = await folder.load({ path: "repos/github.com/acme/web" }, signal);
			assert.equal(second.ok, false);
			assert.equal(readFileSync(path.join(outside, "notes.txt"), "utf8"), "mine\n");
			assert.equal(existsSync(path.join(outside, "repos")), false);
		} finally {
			if (lstatSync(root).isSymbolicLink()) {
				rmSync(root);
				mkdirSync(root);
			}
			close();
		}
	} finally {
		rmSync(outside, { recursive: true, force: true });
	}
});
