import {
	ProviderResourceCleanups,
	type ProviderResourceCleanupsProps,
} from "./ProviderResourceCleanups";

/**
 * What one connection left at its provider: an old webhook, token or installation whose removal
 * Hephaestus could not confirm. It renders nothing until something waits or the read fails, so a
 * connection with nothing to remove shows no part for it.
 */
export function WorkspaceConnectionCleanups(props: ProviderResourceCleanupsProps) {
	const { state } = props;
	if (state.status === "loading" || (state.status === "ready" && state.cleanups.length === 0)) {
		return null;
	}
	return <ProviderResourceCleanups {...props} />;
}
