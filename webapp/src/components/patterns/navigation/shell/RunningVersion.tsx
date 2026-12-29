import { DropdownMenuItem } from "@/components/ui/dropdown-menu";
import { copyToClipboard } from "@/lib/clipboard";
import { buildText, type RunningBuild } from "@/lib/running-build";
import { isRelease } from "@/lib/source-links";
import { hasText } from "@/lib/text";

export interface RunningVersionProps {
	/** The name of a deployment that is not production, such as "Staging". */
	environmentName?: string;
	build: RunningBuild;
}

/**
 * What runs here, at the end of the account menu. A deployment that is not production has its name in
 * front. The entry copies the text that a bug report needs. The About page links the sources.
 */
export function RunningVersion({ environmentName, build }: RunningVersionProps) {
	return (
		<DropdownMenuItem
			variant="quiet"
			className="min-w-0"
			onSelect={() => copyToClipboard(buildText(environmentName, build), "Version details copied")}
		>
			{environmentName === undefined ? (
				<span className="sr-only">Hephaestus</span>
			) : (
				<span className="truncate">{environmentName}</span>
			)}
			<span className="shrink-0 tabular-nums">{shortVersion(build, environmentName)}</span>
			<span className="sr-only">Copy version details</span>
		</DropdownMenuItem>
	);
}

/** A build between two releases has no number, so its commit stands in for one, or else the name of the server. */
function shortVersion({ version, commit }: RunningBuild, environmentName: string | undefined) {
	if (isRelease(version)) {
		return version;
	}
	if (hasText(commit)) {
		return commit.slice(0, 7);
	}
	return environmentName === undefined ? version : undefined;
}
