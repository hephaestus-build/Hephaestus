import { Link } from "@tanstack/react-router";
import { useId } from "react";

import { SettingRow } from "@/components/patterns/forms/SettingGroup";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import { workspaceSetupRows } from "./workspace-setup";
import type { WorkspaceSetupSummaryState } from "./WorkspaceSetupSummary";

interface WorkspaceSetupLinksProps {
	workspaceSlug: string;
	setup: WorkspaceSetupSummaryState;
	notices: PanelState<{ open: number }>;
	showAgain?: { onShow: () => void; pending: boolean };
}

function setupStatus(state: WorkspaceSetupSummaryState) {
	if (state.status === "loading") {
		return "Checking setup…";
	}
	if (state.status === "error") {
		return "Setup status is unavailable.";
	}
	const steps = workspaceSetupRows(state.facts);
	const done = steps.filter((step) => step.status === "done").length;
	return `${done} of ${steps.length} done`;
}

function noticeStatus(state: WorkspaceSetupLinksProps["notices"]) {
	if (state.status === "loading") {
		return "Checking connection notices…";
	}
	if (state.status === "error") {
		return "Connection notices are unavailable.";
	}
	return `${state.open} open ${state.open === 1 ? "notice" : "notices"}`;
}

export function WorkspaceSetupLinks({
	workspaceSlug,
	setup,
	notices,
	showAgain,
}: WorkspaceSetupLinksProps) {
	const params = { workspaceSlug };
	const setupId = useId();
	const recoverFocus = useFocusOnLeave(setupId);
	return (
		<div className="divide-y">
			<SettingRow label="Workspace setup" description={setupStatus(setup)}>
				<InlineLink
					id={setupId}
					render={<Link to="/w/$workspaceSlug/overview" params={params} hash="setup-summary" />}
				>
					Setup
				</InlineLink>
			</SettingRow>
			<SettingRow label="Integrations" description={noticeStatus(notices)}>
				<InlineLink render={<Link to="/w/$workspaceSlug/integrations" params={params} />}>
					Connection notices
				</InlineLink>
			</SettingRow>
			{showAgain !== undefined && (
				<SettingRow label="Overview checklist">
					<Button
						ref={recoverFocus}
						variant="outline"
						size="sm"
						pending={showAgain.pending}
						onClick={showAgain.onShow}
						data-agent-confirm="Shows Get started again in this workspace."
					>
						Show Get started again
					</Button>
				</SettingRow>
			)}
		</div>
	);
}
