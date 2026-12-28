import { lstat, mkdir, readdir, realpath, symlink } from "node:fs/promises";
import path from "node:path";

import { z } from "zod";

const tree = "scm.repository.tree";
const repository = "repos/reviewed";
const manifest = z.object({
	files: z.array(z.object({ kind: z.string(), file: z.object({ path: z.string() }) })),
	citableTexts: z.array(z.object({ source: z.string(), stagedPath: z.string() })).default([]),
});

export function capturedFiles(index: unknown) {
	const { files, citableTexts } = manifest.parse(index);
	const inventory = new Map<string, string>();
	for (const { kind, file } of files) {
		if (inventory.has(file.path)) {
			throw new Error("The capture manifest lists a file twice");
		}
		inventory.set(file.path, kind);
	}
	for (const text of citableTexts) {
		if (inventory.has(text.stagedPath) && inventory.get(text.stagedPath) !== text.source) {
			throw new Error("The capture manifest assigns a file to two sources");
		}
		inventory.set(text.stagedPath, text.source);
	}
	return inventory;
}

function relativePath(value: string) {
	const target = value.replace(/^@/u, "").replace(/^\.\//u, "").replace(/\/$/u, "");
	if (target === "" || target === ".") {
		return ".";
	}
	if (
		/[\\\p{Cc}]/u.test(target) ||
		target
			.split("/")
			.some((part) => part === "" || part === "." || part === ".." || part === ".git")
	) {
		throw new Error("Use a relative path from the captured work");
	}
	return target;
}

async function* treeFiles(root: string, directory: string): AsyncGenerator<string> {
	for (const entry of await readdir(path.join(root, directory), { withFileTypes: true })) {
		const file = `${directory}/${entry.name}`;
		if (entry.name === ".git" || /[\\\p{Cc}]/u.test(entry.name)) {
			continue;
		}
		if (entry.isDirectory()) {
			yield* treeFiles(root, file);
		} else if (entry.isFile()) {
			yield file;
		}
	}
}

/** The tool inventory is a subset of the server's capture, with no links or Git internals. */
export async function declaredFiles(
	folder: string,
	index: ReadonlyMap<string, string>,
	sources: readonly string[],
) {
	const root = await realpath(folder);
	const allowed = new Set(sources);
	const names = new Map<string, string>();
	for (const [file, kind] of index) {
		if (allowed.has(kind) && !file.split("/").includes(".git")) {
			names.set(relativePath(file), kind);
		}
	}
	const treeHead = `${repository}/.git/HEAD`;
	const checkout =
		allowed.has(tree) &&
		index.get(treeHead) === tree &&
		(await realpath(path.join(root, repository))) === path.join(root, repository);
	if (checkout) {
		for await (const file of treeFiles(root, repository)) {
			if (!index.has(file)) {
				names.set(file, tree);
			}
		}
	}
	const entries = [...names.entries()].toSorted(([a], [b]) => a.localeCompare(b));
	async function open(target: string) {
		const name = relativePath(target);
		if (!names.has(name)) {
			throw new Error("That path is outside the task's captured sources");
		}
		const absolute = path.join(root, name);
		const entry = await lstat(absolute);
		if ((await realpath(absolute)) !== absolute || !entry.isFile()) {
			throw new Error("The captured path is not a regular file");
		}
		return absolute;
	}
	return {
		open,
		async populate(directory: string) {
			// A checkout carries its pinned history. Git needs the whole directory to resolve it.
			const useCheckout =
				checkout &&
				![...index].some(([name, kind]) => name.startsWith(`${repository}/`) && !allowed.has(kind));
			if (useCheckout) {
				const target = path.join(directory, repository);
				await mkdir(path.dirname(target), { recursive: true });
				await symlink(path.join(root, repository), target);
			}
			for (const [file] of entries) {
				if (useCheckout && file.startsWith(`${repository}/`)) {
					continue;
				}
				const target = path.join(directory, file);
				await mkdir(path.dirname(target), { recursive: true });
				await symlink(await open(file), target);
			}
		},
		select(target: string) {
			const given = relativePath(target);
			const result = entries.filter(
				([name]) => given === "." || name === given || name.startsWith(`${given}/`),
			);
			if (result.length === 0 && given !== ".") {
				throw new Error("That path is outside the task's captured sources");
			}
			return result;
		},
		whole(searched: ReadonlySet<string>) {
			return [...allowed].filter(
				(kind) =>
					entries.some(([, source]) => source === kind) &&
					entries.every(([file, source]) => source !== kind || searched.has(file)),
			);
		},
	};
}
