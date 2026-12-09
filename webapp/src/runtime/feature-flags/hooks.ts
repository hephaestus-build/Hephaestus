import { queryOptions, useQuery } from "@tanstack/react-query";
import { ZodError, z } from "zod";

import { getUserFeatures } from "@tumaet/hephaestus-sdk/generated/sdk.gen";
import type { FeatureFlags } from "@tumaet/hephaestus-sdk/generated/types.gen";
import { getUserFeaturesQueryKey } from "@tumaet/hephaestus-ui/query/@tanstack/react-query.gen";
import { useAuth } from "@/runtime/auth/AuthContext";
import { retryQuery } from "@/runtime/tanstack-query/query-defaults";

export type FeatureFlagName = keyof FeatureFlags;

/**
 * Spelled out rather than imported from `@tumaet/hephaestus-sdk/generated/zod.gen`: this module is in the entry bundle, and a
 * lazy route also imports schemas from that one generated module. Rolldown cannot split a module
 * across chunks, so the import would move every schema that any route uses into the entry.
 * `satisfies` fails the build when `FeatureFlags` gains a flag that this list lacks. A flag the
 * server adds later is dropped, not rejected.
 */
const featureFlagsSchema = z.object({
	PAGE_EXPERIENCE_METRICS: z.boolean(),
	PAGE_TOOLS: z.boolean(),
}) satisfies z.ZodType<FeatureFlags>;

/** A malformed answer is a failed read, never a set of closed gates. */
async function fetchFeatureFlags(): Promise<FeatureFlags> {
	const { data } = await getUserFeatures({ throwOnError: true });
	return featureFlagsSchema.parse(data);
}

/** The signed-in reader's flags. Outside React, read them through the query client with these. */
export const featureFlagsQueryOptions = queryOptions({
	queryKey: getUserFeaturesQueryKey(),
	queryFn: fetchFeatureFlags,
	staleTime: 60_000,
	// A malformed answer reads the same on every retry.
	retry: (failureCount, error) => !(error instanceof ZodError) && retryQuery(failureCount, error),
});

function useFeatureFlagsQuery(): {
	data: FeatureFlags | undefined;
	isLoading: boolean;
	isError: boolean;
} {
	const { isAuthenticated } = useAuth();

	return useQuery({
		...featureFlagsQueryOptions,
		enabled: isAuthenticated,
	});
}

export function useFeatureFlags() {
	const { data, isLoading, isError } = useFeatureFlagsQuery();

	return {
		flags: data,
		isLoading,
		isError,
	};
}
