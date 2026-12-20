import { main, packageName, root, type Sources } from "./paths.ts";

// Project teams and item adapters expose specific interfaces. A grant on a retired
// root has no equivalent. Keep it unresolved instead of granting all of Work.
const contracts = new Map<string, [owner: string, name: string]>([
	["project", ["workspaces", "?"]],
	["project::spi", ["workspaces", "project-teams"]],
	["conversation", ["mentor", "conversation"]],
	["conversation::spi", ["mentor", "conversation-spi"]],
	["relationship", ["mentor", "relationship"]],
	["notification", ["delivery", "notification"]],
	["notification::reports", ["delivery", "notification-reports"]],
	["activity", ["work", "activity"]],
	["activity::spi", ["work", "activity-spi"]],
	["contributors", ["work", "contributors"]],
	["integration.submission", ["work", "submission"]],
	["evidence", ["work", "evidence"]],
	["evidence::capture", ["work", "evidence-capture"]],
	["integration.chat", ["work", "?"]],
	["integration.chat::item", ["work", "chat-item"]],
	["integration.docs", ["work", "?"]],
	["integration.docs::item", ["work", "docs-item"]],
]);

function nestedContract(key: string, paths: Sources) {
	const contract = contracts.get(key);
	if (!contract) {
		return;
	}
	const [owner] = contract;
	const [parent = ""] = key.split("::");
	const info = `${parent.replaceAll(".", "/")}/package-info.java`;
	if (paths.get(main + info) !== `${main}${owner}/${info}`) {
		return;
	}
	return contract;
}

export function nestedGrant(key: string, paths: Sources) {
	const contract = nestedContract(key, paths);
	if (!contract) {
		return;
	}
	const [owner, name] = contract;
	return name === "?" ? name : `${owner}::${name}`;
}

const declaration =
	/^@(?<prefix>org\.springframework\.modulith\.)?ApplicationModule\b(?:\((?:[^()/]|\/\/[^\n]*)*\))?$/mu;
const imported = "import org.springframework.modulith.ApplicationModule;";

export function nestedDescriptor(file: string, source: string, paths: Sources) {
	if (!file.startsWith(main) || !file.endsWith("/package-info.java") || !paths.has(file)) {
		return;
	}
	const pkg = packageName(file).slice(root.length + 1);
	const grant = nestedContract(pkg, paths)?.[1];
	if (grant !== undefined) {
		const module = declaration.exec(source);
		if (!module || /\bOPEN\b/u.test(module[0])) {
			throw new Error(`Expected a closed source module: ${file}`);
		}
		const replacement =
			grant === "?" ? "" : `@${module.groups?.prefix ?? ""}NamedInterface("${grant}")`;
		const edits = new Map([[module[0], replacement]]);
		if (source.includes(imported)) {
			edits.set(
				imported,
				replacement ? imported.replace("ApplicationModule", "NamedInterface") : "",
			);
		}
		return edits;
	}
	const key = pkg.replace(/\.(?<part>\w+)$/u, "::$1");
	const alias = nestedContract(key, paths)?.[1];
	if (alias === undefined) {
		return;
	}
	const name = `"${pkg.slice(pkg.lastIndexOf(".") + 1)}"`;
	if (!source.includes(`NamedInterface(${name})`) || source.split(name).length !== 2) {
		throw new Error(`Unexpected nested interface: ${file}`);
	}
	return new Map([[name, `"${alias}"`]]);
}

// Reconstruct the expected descriptor from its original Git blob. The header
// repair and the proof must not take imports or annotations from recipe output.
export function projectedDescriptor(file: string, source: string, paths: Sources) {
	let result = source;
	for (const [from, to] of nestedDescriptor(file, source, paths) ?? []) {
		result = to === "" ? result.replace(`${from}\n`, "") : result.replace(from, to);
	}
	return result;
}
