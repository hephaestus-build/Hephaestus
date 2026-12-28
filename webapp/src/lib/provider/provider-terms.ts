import type { RepositoryInfo, WorkItem } from "@/api/types.gen";

export type ProviderType = "GITHUB" | "GITLAB" | "UNKNOWN";

/** Lowercase slug used for the `data-provider` CSS attribute. */
export type ProviderSlug = Lowercase<ProviderType>;

export interface ProviderTerminology {
	readonly displayName: string;
	readonly pullRequest: string;
	readonly pullRequests: string;
	/** What the provider writes before a pull request's number; an issue's is `#` everywhere. */
	readonly pullRequestSigil: string;
	readonly pullRequestShort: string;
	readonly pullRequestsShort: string;
	readonly repository: string;
	readonly repositories: string;
	readonly organization: string;
}

const TERMS = {
	UNKNOWN: {
		displayName: "Source",
		pullRequest: "Pull or merge request",
		pullRequests: "Pull or merge requests",
		pullRequestSigil: "",
		pullRequestShort: "PR or MR",
		pullRequestsShort: "PRs or MRs",
		repository: "Repository or project",
		repositories: "Repositories or projects",
		organization: "Organization or group",
	},
	GITHUB: {
		displayName: "GitHub",
		pullRequest: "Pull request",
		pullRequests: "Pull requests",
		pullRequestSigil: "#",
		pullRequestShort: "PR",
		pullRequestsShort: "PRs",
		repository: "Repository",
		repositories: "Repositories",
		organization: "Organization",
	},
	GITLAB: {
		displayName: "GitLab",
		pullRequest: "Merge request",
		pullRequests: "Merge requests",
		pullRequestSigil: "!",
		pullRequestShort: "MR",
		pullRequestsShort: "MRs",
		repository: "Project",
		repositories: "Projects",
		organization: "Group",
	},
} as const satisfies Record<ProviderType, ProviderTerminology>;

export type ProviderTerm = keyof ProviderTerminology;

/** An activity source backed by the repository ledger. */
export function hasScmActivity(provider: string | null | undefined): provider is ProviderType {
	return provider === "GITHUB" || provider === "GITLAB";
}

/** Returns the terminology map for the given provider. */
export function getProviderTerms(provider: ProviderType): ProviderTerminology {
	return TERMS[provider];
}

/** The current ledger describes activity on the code host's projects or repositories. */
export const PROJECT_ACTIVITY_LABEL = "Project activity";

/**
 * A pull request or issue as its provider writes it: "Hephaestus #2310", "Hephaestus !42", and the
 * number alone when the repository is not known.
 */
export function workReference(
	provider: ProviderType,
	work: Pick<WorkItem, "type" | "number"> & { repository?: Pick<RepositoryInfo, "name"> },
): string {
	const sigil = work.type === "PULL_REQUEST" ? TERMS[provider].pullRequestSigil : "#";
	const number = `${sigil}${work.number}`;
	return work.repository ? `${work.repository.name} ${number}` : number;
}

const SLUGS = {
	UNKNOWN: "unknown",
	GITHUB: "github",
	GITLAB: "gitlab",
} as const satisfies Record<ProviderType, ProviderSlug>;

/** Converts a ProviderType to its lowercase slug for `data-provider` attributes. */
export function getProviderSlug(provider: ProviderType): ProviderSlug {
	return SLUGS[provider];
}

export function isScmProvider(provider: string | null | undefined): provider is ProviderType {
	return provider === "GITHUB" || provider === "GITLAB";
}

export function toScmProviderType(provider: string | null | undefined): ProviderType {
	return provider === "GITLAB" || provider === "GITHUB" ? provider : "UNKNOWN";
}
