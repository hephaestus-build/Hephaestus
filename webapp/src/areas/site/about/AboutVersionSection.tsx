import { Link } from "@tanstack/react-router";

import { CopyButton } from "@/components/ui/copy-button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { InlineLink } from "@/components/ui/inline-link";
import { buildText, type RunningBuild } from "@/lib/running-build";
import { commitUrl, releaseNotesUrl, REPOSITORY_URL } from "@/lib/source-links";
import { hasText } from "@/lib/text";

export interface AboutVersionSectionProps {
	/** The name of this deployment, such as "Production". Absent where the operator gave none. */
	environmentName?: string;
	build: RunningBuild;
	/** Whether this server publishes Hephaestus in numbers. */
	showPublicUsage: boolean;
}

/** What runs on this server, and where its source and its release notes are. */
export function AboutVersionSection({
	environmentName,
	build,
	showPublicUsage,
}: AboutVersionSectionProps) {
	const { version, commit } = build;
	return (
		<section aria-labelledby="about-version-heading" className="space-y-4 rounded-xl border p-5">
			<div className="flex items-center justify-between gap-2">
				<h2 id="about-version-heading" className="font-medium">
					This server
				</h2>
				<CopyButton aria-label="Copy build details" value={buildText(environmentName, build)} />
			</div>
			<DescriptionList variant="compact">
				{hasText(environmentName) && (
					<DescriptionListRow label="Environment">{environmentName}</DescriptionListRow>
				)}
				<DescriptionListRow label="Version">{version}</DescriptionListRow>
				{hasText(commit) && (
					<DescriptionListRow label="Commit">
						<InlineLink tone="prose" href={commitUrl(commit)} external>
							<span className="font-mono">{commit.slice(0, 7)}</span>
						</InlineLink>
					</DescriptionListRow>
				)}
			</DescriptionList>
			<div className="flex flex-wrap gap-x-5 gap-y-2 border-t pt-4 text-sm">
				<InlineLink href={releaseNotesUrl(build.version)} external>
					What’s new
				</InlineLink>
				<InlineLink href={REPOSITORY_URL} external>
					Source code
				</InlineLink>
				<InlineLink href={`${REPOSITORY_URL}/blob/main/LICENSE`} external>
					MIT license
				</InlineLink>
				{showPublicUsage && (
					<InlineLink render={<Link to="/usage" />}>Hephaestus in numbers</InlineLink>
				)}
			</div>
		</section>
	);
}
