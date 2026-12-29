import type { WorkspaceProviders } from "@/api/types.gen";
import { getProviderLabel } from "./provider-labels";

export const APP_INSTALLATION_PROVIDER = "GITHUB";
export const APP_INSTALLATION_PROVIDER_LABEL = getProviderLabel(APP_INSTALLATION_PROVIDER);
export const APP_INSTALLATIONS_LABEL = `${APP_INSTALLATION_PROVIDER_LABEL} installations`;

export function offersAppInstallations(providers: WorkspaceProviders | undefined): boolean {
	return providers?.available.some(({ kind }) => kind === APP_INSTALLATION_PROVIDER) === true;
}
