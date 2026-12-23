import { Link } from "@tanstack/react-router";
import { InfoIcon, XCircleIcon } from "lucide-react";

import { connectFailureText } from "@/areas/connections/lib/connect-failure";
import { Button } from "@/components/ui/button";
import { Card, CardContent } from "@/components/ui/card";

const TITLES = {
	success: "Open your integrations to see whether it is connected",
	error: "We could not connect the integration",
	none: "Open an integration from workspace administration",
};

interface ConnectOutcomeCardProps {
	/** What the provider's answer said, or undefined for a visit without one. */
	status?: "success" | "error";
	/** The reason code of a failure. */
	reason?: string;
	/** The workspace whose integrations the button opens. Without one it opens the app. */
	workspaceSlug?: string;
}

/**
 * How a connect attempt ended when no workspace came back with the answer. The card cannot read a
 * stored connection, so it reports no success and leads to the page that can.
 */
export function ConnectOutcomeCard({ status, reason, workspaceSlug }: ConnectOutcomeCardProps) {
	return (
		<Card>
			<CardContent className="flex flex-col items-center gap-4 py-8">
				{status === "error" ? (
					<XCircleIcon className="size-12 text-destructive" />
				) : (
					<InfoIcon className="size-12 text-muted-foreground" />
				)}
				<div className="text-center">
					<h1 className="text-xl font-semibold">{TITLES[status ?? "none"]}</h1>
					{status === "error" && (
						<p className="mt-2 text-sm wrap-anywhere text-muted-foreground">
							{connectFailureText(reason)}
						</p>
					)}
				</div>
				{workspaceSlug === undefined ? (
					<Button render={<Link to="/" />}>Back to app</Button>
				) : (
					<Button
						render={<Link to="/w/$workspaceSlug/admin/integrations" params={{ workspaceSlug }} />}
					>
						Open integrations
					</Button>
				)}
			</CardContent>
		</Card>
	);
}
