import { hasText } from "@/lib/text";

/** Sign-in providers can include registrations without a work integration. */
const PROVIDER_LABELS: Record<string, string> = {
	GITHUB: "GitHub",
	GITLAB: "GitLab",
	SLACK: "Slack",
	FIGMA: "Figma",
	OUTLINE: "Outline",
	OIDC: "Single sign-on",
	DEV: "Dev sign-in",
};

/**
 * Human label for a provider type. A missing type, and one this build has no name for, read as
 * `fallback` — "that provider" in prose; a badge passes its own — and never as the wire value.
 */
export function getProviderLabel(providerType?: string | null, fallback = "that provider"): string {
	if (!hasText(providerType)) {
		return fallback;
	}
	const key = providerType.toUpperCase();
	return Object.hasOwn(PROVIDER_LABELS, key) ? (PROVIDER_LABELS[key] ?? fallback) : fallback;
}
