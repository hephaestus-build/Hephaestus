import { CopyButton } from "@/components/ui/copy-button";
import { ProviderLink } from "@/integrations/items/ProviderLink";
import { GitLabReference } from "./Reference";
import css from "@/integrations/gitlab/foundations/Colors.module.css";

/** The short hash of a commit, linked when the tool sent its address, with the whole hash to copy. */
export function CommitRef({ sha, url, label }: { sha: string; url?: string; label: string }) {
	return (
		<span className={css.pair}>
			<ProviderLink href={url}>
				<GitLabReference value={{ kind: "commit", sha: sha.slice(0, 8) }} register="compact" />
			</ProviderLink>
			<CopyButton value={sha} aria-label={label} />
		</span>
	);
}
