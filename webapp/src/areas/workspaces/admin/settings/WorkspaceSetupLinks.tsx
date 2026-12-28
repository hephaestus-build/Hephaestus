import { Link } from "@tanstack/react-router";
import { useId } from "react";

import { workspaceSetupRows } from "@/areas/workspaces/admin/overview/workspace-setup";
import type { WorkspaceSetupSummaryState } from "@/areas/workspaces/admin/overview/WorkspaceSetupSummary";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";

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
		<ItemGroup variant="outline" render={<ul />}>
			<Item render={<li />} variant="row">
				<ItemContent>
					<ItemTitle>
						<InlineLink
							id={setupId}
							render={<Link to="/w/$workspaceSlug/overview" params={params} hash="setup-summary" />}
						>
							Setup
						</InlineLink>
					</ItemTitle>
					<ItemDescription>{setupStatus(setup)}</ItemDescription>
				</ItemContent>
			</Item>
			<Item render={<li />} variant="row">
				<ItemContent>
					<ItemTitle>
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/integrations"
									params={params}
									hash="connection-notices"
								/>
							}
						>
							Connection notices
						</InlineLink>
					</ItemTitle>
					<ItemDescription>{noticeStatus(notices)}</ItemDescription>
				</ItemContent>
			</Item>
			{showAgain !== undefined && (
				<Item render={<li />} variant="row">
					<ItemContent>
						<ItemTitle>Overview checklist</ItemTitle>
					</ItemContent>
					<ItemActions>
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
					</ItemActions>
				</Item>
			)}
		</ItemGroup>
	);
}
