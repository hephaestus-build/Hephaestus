/** A dependency must already exist, so a forward reference, self-link or cycle fails at its first row. */
export function moduleGraph(source: string) {
	const edges = new Map<string, ReadonlySet<string>>();
	const modules = new Set<string>();
	for (const line of source.replace(/\r?\n$/u, "").split(/\r?\n/u)) {
		const [name = "", uses = "", purpose = "", extra] = line.split("\t");
		const dependencies = uses === "-" ? [] : uses.split(" ");
		const direct = new Set(dependencies);
		if (
			extra !== undefined ||
			!purpose.trim() ||
			edges.has(name) ||
			direct.size !== dependencies.length ||
			dependencies.some((dependency) => !edges.has(dependency))
		) {
			throw new Error(`Invalid module row: ${line}`);
		}
		if (/^[a-z][a-z0-9]*$/u.test(name)) {
			if (dependencies.some((dependency) => !modules.has(dependency))) {
				throw new Error(`Invalid module dependency: ${line}`);
			}
			modules.add(name);
			// Checks also read the module list of earlier commits, which has areas.
		} else if (/^(?:areas\/[a-z]+\/[a-z]+|domain\/[a-z]+)$/u.test(name)) {
			if (direct.size !== 1 || !modules.has(uses)) {
				throw new Error(`Invalid owner: ${line}`);
			}
		} else {
			const parent = name.slice(0, name.lastIndexOf("/"));
			if (
				!/^(?:[a-z]+\/(?:[a-z]+|[A-Z][A-Za-z0-9]*\.java)|context\/integrations\/[a-z]+)$/u.test(
					name,
				) ||
				!direct.has(parent) ||
				dependencies.some(
					(dependency) => dependency !== parent && !dependency.startsWith(`${parent}/`),
				)
			) {
				throw new Error(`Invalid part: ${line}`);
			}
		}
		edges.set(name, direct);
	}
	return edges;
}
