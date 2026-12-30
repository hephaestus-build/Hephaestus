import { setupSource } from "@/areas/connections/lib/settings";
import { Button } from "@/components/ui/button";

const GitHubIcon = setupSource("GITHUB").mark;

export function WorkspaceGitHubInstall({
	workspaceSlug,
	onInstall,
	pending,
}: {
	workspaceSlug: string;
	onInstall: () => void;
	pending: boolean;
}) {
	return (
		<>
			<p className="text-sm">
				Install the Hephaestus app on a GitHub account or organization you own. On GitHub, choose
				which repositories to share with <strong className="wrap-anywhere">{workspaceSlug}</strong>.
			</p>
			<Button className="self-start" onClick={onInstall} pending={pending}>
				{GitHubIcon && <GitHubIcon aria-hidden data-icon="inline-start" />}
				{pending ? "Opening GitHub…" : "Continue to GitHub"}
			</Button>
		</>
	);
}
