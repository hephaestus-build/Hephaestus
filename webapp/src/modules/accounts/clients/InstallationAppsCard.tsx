import { useState } from "react";
import type { InstallationApp } from "@/api/types.gen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";
import { providerName } from "./IntegrationAppsCard";

export interface InstallationAppsCardProps {
	state: PanelState<{ apps: InstallationApp[] }>;
	pending: boolean;
	error?: string;
	onChoose: (id: string, allowed: boolean) => void;
}

export function InstallationAppsCard({
	state,
	pending,
	error,
	onChoose,
}: InstallationAppsCardProps) {
	const [withdraw, setWithdraw] = useState<InstallationApp | null>(null);
	return (
		<Card>
			<CardHeader>
				<CardTitle render={<h2>Installation apps</h2>} />
				<CardDescription>
					Allow one app per server for this organization. You can withdraw access at any time.
				</CardDescription>
			</CardHeader>
			<CardContent className="grid gap-4">
				{state.status === "loading" && <Skeleton className="h-16" />}
				{state.status === "error" && (
					<QueryErrorAlert title="We could not load installation apps" {...state} />
				)}
				{state.status === "ready" && state.apps.length === 0 && (
					<p className="text-sm text-muted-foreground">The installation offers no apps.</p>
				)}
				{state.status === "ready" &&
					state.apps.map((app) => (
						<div key={app.id} className="flex flex-wrap items-center justify-between gap-3">
							<div className="min-w-0 space-y-1">
								<div className="flex flex-wrap items-center gap-2">
									<span className="font-medium">{providerName(app.kind)}</span>
									{app.allowed && <Badge variant="secondary">Allowed</Badge>}
								</div>
								<p className="text-sm break-all">
									{app.serverUrl} · Client ID {app.clientId}
								</p>
								{!app.enabled && (
									<p className="text-sm text-muted-foreground">
										An instance admin disabled this app. Your choice still applies when they enable
										it again.
									</p>
								)}
							</div>
							<Button
								variant="outline"
								disabled={pending}
								onClick={() => (app.allowed ? setWithdraw(app) : onChoose(app.id, true))}
							>
								{app.allowed ? "Withdraw access" : "Allow app"}
							</Button>
						</div>
					))}
				{error !== undefined && (
					<p role="alert" className="text-sm text-destructive">
						{error}
					</p>
				)}
				<ConfirmDialog
					subject={withdraw}
					title={(app) => `Withdraw access to the ${providerName(app.kind)} app?`}
					description={(app) =>
						`${app.serverUrl} · ${
							app.clientId
						}. Sign-ins and connections that use this app will stop for this organization. Accounts stay. Allow the same app again to resume connections that still have valid access.`
					}
					confirmLabel="Withdraw access"
					onConfirm={(app) => onChoose(app.id, false)}
					onClose={() => setWithdraw(null)}
					agentHidden
				/>
			</CardContent>
		</Card>
	);
}
