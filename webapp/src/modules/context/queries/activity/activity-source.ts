import type { ProviderReference, ProviderOrigin, WorkspaceListItem } from "@/api/types.gen";
import { isAvailableReference } from "@/domain/navigation/reference-visibility";
import { toolKey } from "@/modules/context/queries/work/work-address";

export function activitySources(sites: readonly ProviderReference[]) {
	const sources = new Map<string, ProviderOrigin>();
	for (const site of sites) {
		if (isAvailableReference(site)) {
			const { origin, title } = site;
			const account =
				site.kind === "tool" && title !== undefined && title.trim() !== "" && title !== origin.name;
			sources.set(
				origin.sourceKey,
				account ? { ...origin, name: `${origin.name} · ${title}` } : origin,
			);
		}
	}
	return [...sources.values()].sort((a, b) => a.sourceKey.localeCompare(b.sourceKey));
}

/** The connections that the page reads now, by key: those of the chosen tools, else all of them. */
export function sourcesOfTools(
	workspace: Pick<WorkspaceListItem, "activitySources" | "workSources"> | undefined,
	tools?: readonly string[],
) {
	const chosen = (sites: readonly ProviderReference[] = []) =>
		activitySources(sites).filter(
			({ provider }) => tools === undefined || tools.includes(toolKey(provider)),
		);
	const code = chosen(workspace?.activitySources);
	const other = chosen(workspace?.workSources);
	return {
		providers: [...new Set([...code, ...other].map(({ provider }) => provider))],
		/** The sources of the tools with code. */
		code: code.map(({ sourceKey }) => sourceKey),
		/** The sources of the other tools. */
		other: other.map(({ sourceKey }) => sourceKey),
	};
}
