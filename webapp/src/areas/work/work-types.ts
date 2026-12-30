import { adapters } from "@/integrations/registry";

/**
 * The type of work that a key names, as its tool declares it: `gitlab.merge_request` is Merge
 * requests of GitLab. `workType` of the registry needs the tool. An address names a type by its
 * key alone, so this looks through every tool.
 */
export function typeOfKey(key: string) {
	return adapters
		.flatMap(({ provider, name, activityMeasures = [] }) =>
			activityMeasures.map((type) => ({ ...type, provider, tool: name })),
		)
		.find((type) => type.key === key);
}

export type WorkType = NonNullable<ReturnType<typeof typeOfKey>>;
