export interface Example {
	moduleExport: {
		[key: string]: unknown;
		parameters?: { [key: string]: unknown; docs?: Record<string, unknown> };
	};
	usesMount?: boolean;
}

/** Storybook adds source and descriptions to the export. Any change to setup gets its own preview. */
function usesSharedPreview({ moduleExport, usesMount }: Example) {
	const { parameters = {} } = moduleExport;
	return (
		usesMount !== true &&
		Object.keys(moduleExport).every((key) => ["name", "play", "parameters"].includes(key)) &&
		Object.keys(parameters).every((key) => key === "docs") &&
		Object.keys(parameters.docs ?? {}).every((key) => key === "source" || key === "description")
	);
}

/** A play runs in Canvas. Give it a link beside its starting state when that state is already visible. */
export function groupExamples<T extends Example>(stories: readonly T[]) {
	const groups: { story: T; interactions: T[] }[] = [];
	let shared: T[] | undefined;
	for (const story of stories) {
		const sameSetup = usesSharedPreview(story);
		if (sameSetup && shared && typeof story.moduleExport.play === "function") {
			shared.push(story);
			continue;
		}
		const interactions: T[] = [];
		groups.push({ story, interactions });
		if (sameSetup) {
			shared ??= interactions;
		}
	}
	return groups;
}
