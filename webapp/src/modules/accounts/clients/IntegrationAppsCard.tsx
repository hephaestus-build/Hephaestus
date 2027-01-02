import { useId, useRef, useState } from "react";
import type { AppProvider, AppRegistrations, IntegrationApp } from "@/api/types.gen";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Badge } from "@/components/ui/badge";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldLabel, FieldDescription } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import {
	Select,
	SelectTrigger,
	SelectValue,
	SelectContent,
	requireSelection,
} from "@/components/ui/select";
import { Skeleton } from "@/components/ui/skeleton";
import { loginProvider } from "@/domain/accounts/login";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { PanelState } from "@/lib/panel-state";
import type { AppChange } from "./shared/app-change";

const scopeText = {
	instance: "Offer apps to all organizations. An organization can use its own app instead.",
	organization: "Share these apps across the workspaces in this organization.",
	workspace: "These apps link accounts only in this workspace. They cannot sign anyone in.",
};
export interface IntegrationAppsCardProps {
	scope: keyof typeof scopeText;
	state: PanelState<AppRegistrations>;
	pending: boolean;
	error?: string;
	onSave: (change: AppChange) => Promise<boolean>;
	onDismissError: () => void;
}

export function providerName(kind: string) {
	const { recognized, name } = loginProvider(kind);
	return recognized ? name : kind;
}

function AppForm({
	provider,
	app,
	pending,
	onSave,
	onClose,
}: Pick<IntegrationAppsCardProps, "pending" | "onSave"> & {
	provider: AppProvider;
	app?: IntegrationApp;
	onClose: () => void;
}) {
	const label = useId();
	const [server, setServer] = useState(app?.serverUrl ?? provider.serverUrls[0] ?? "");
	const [client, setClient] = useState("");
	const [nativeId, setNativeId] = useState("");
	const [secret, setSecret] = useState("");
	const [signing, setSigning] = useState("");
	const [scopes, setScopes] = useState(() =>
		provider.optionalScopes.filter((scope) => app?.scopes.includes(scope) === true),
	);
	const changed = provider.optionalScopes.some(
		(scope) => scopes.includes(scope) !== app?.scopes.includes(scope),
	);
	const signingRequired = provider.signingSecret && !app;
	async function save() {
		if (pending) {
			return;
		}
		const change: AppChange = app
			? {
					mode: "update",
					id: app.id,
					body: {
						version: app.version,
						clientSecret: secret || undefined,
						signingSecret: signing || undefined,
						optionalScopes: changed ? scopes : undefined,
					},
				}
			: {
					mode: "register",
					body: {
						kind: provider.kind,
						serverUrl: server,
						clientId: client.trim(),
						clientSecret: secret,
						nativeAppId: nativeId.trim() || undefined,
						signingSecret: signing || undefined,
						optionalScopes: scopes,
					},
				};
		if (await onSave(change)) {
			onClose();
		}
	}
	return (
		<form
			data-agent-hidden
			className="grid gap-4"
			onSubmit={(event) => {
				event.preventDefault();
				void save();
			}}
		>
			<h3 className="font-medium">
				{app ? "Edit" : "Register"} {providerName(provider.kind)} app
			</h3>
			{app ? (
				<p className="text-sm break-all">
					{app.serverUrl} · {app.clientId}
				</p>
			) : (
				<>
					<Field>
						<FieldLabel id={label}>Server</FieldLabel>
						<Select
							items={provider.serverUrls.map((value) => ({ label: value, value }))}
							value={server}
							onValueChange={requireSelection(setServer)}
						>
							<SelectTrigger>
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-labelledby={label} />
						</Select>
					</Field>
					<Field>
						<FieldLabel>Client ID</FieldLabel>
						<Input
							autoComplete="off"
							maxLength={512}
							required
							value={client}
							onChange={(e) => setClient(e.target.value)}
						/>
					</Field>
					{provider.signingSecret && (
						<Field>
							<FieldLabel>App ID</FieldLabel>
							<Input
								autoComplete="off"
								maxLength={128}
								required
								value={nativeId}
								onChange={(e) => setNativeId(e.target.value)}
							/>
						</Field>
					)}
				</>
			)}
			<Field>
				<FieldLabel>{app ? "New client secret" : "Client secret"}</FieldLabel>
				<PasswordInput value={secret} onValueChange={setSecret} autoComplete="off" required={!app}>
					<PasswordInputControl maxLength={4096} />
					<PasswordInputToggle aria-label="Show client secret" />
				</PasswordInput>
				{app && <FieldDescription>Leave a secret blank to keep it.</FieldDescription>}
			</Field>
			{provider.signingSecret && (
				<Field>
					<FieldLabel>{app ? "New signing secret" : "Signing secret"}</FieldLabel>
					<PasswordInput
						value={signing}
						onValueChange={setSigning}
						required={signingRequired}
						autoComplete="off"
					>
						<PasswordInputControl maxLength={4096} />
						<PasswordInputToggle aria-label="Show signing secret" />
					</PasswordInput>
				</Field>
			)}
			{provider.scopes.length > 0 && (
				<div className="space-y-1 text-sm">
					<p className="font-medium">Required permissions</p>
					<p className="break-all text-muted-foreground">{provider.scopes.join(", ")}</p>
				</div>
			)}
			{provider.optionalScopes.length > 0 && (
				<fieldset className="space-y-2">
					<legend className="text-sm font-medium">Optional permissions</legend>
					{provider.optionalScopes.map((scope) => (
						<Field key={scope} orientation="horizontal">
							<Checkbox
								checked={scopes.includes(scope)}
								onCheckedChange={(checked) =>
									setScopes((selected) =>
										checked ? [...selected, scope] : selected.filter((s) => s !== scope),
									)
								}
							/>
							<FieldLabel>{scope}</FieldLabel>
						</Field>
					))}
				</fieldset>
			)}
			<div className="flex flex-wrap gap-2">
				<Button
					type="submit"
					pending={pending}
					disabled={
						app
							? !changed && !secret && !signing
							: !server ||
								!client.trim() ||
								!secret ||
								(signingRequired && (!signing || !nativeId.trim()))
					}
				>
					{app ? "Save changes" : "Register app"}
				</Button>
				<Button variant="outline" type="button" disabled={pending} onClick={onClose}>
					Cancel
				</Button>
			</div>
		</form>
	);
}

function count(number: number, one: string, many: string) {
	return number === 1 ? `1 ${one}` : `${number} ${many}`;
}

function uses(app: IntegrationApp) {
	return [
		count(app.connectionCount, "connection", "connections"),
		app.signInCount > 0 && count(app.signInCount, "sign-in method", "sign-in methods"),
		app.linkedAccountCount > 0 &&
			count(app.linkedAccountCount, "linked account", "linked accounts"),
	]
		.filter((part) => part !== false)
		.join(" · ");
}

function relinking(app: IntegrationApp) {
	if (app.linkedAccountCount === 0) {
		return "";
	}
	return app.linkedAccountCount === 1
		? " One person must link their account again."
		: ` ${app.linkedAccountCount} people must link their accounts again.`;
}

function impact(app: IntegrationApp) {
	if (app.connectionCount === 0) {
		return "No connections use this app.";
	}
	return app.connectionCount === 1
		? "One connection will stop."
		: `${app.connectionCount} connections will stop.`;
}

export function IntegrationAppsCard({
	scope,
	state,
	pending,
	error,
	onSave,
	onDismissError,
}: IntegrationAppsCardProps) {
	const [editor, setEditor] = useState<{ provider: AppProvider; app?: IntegrationApp }>();
	const [disable, setDisable] = useState<IntegrationApp | null>(null);
	const [removal, setRemoval] = useState<IntegrationApp | null>(null);
	const headingRef = useRef<HTMLHeadingElement>(null);
	const keepFocus = useFocusOnLeave(headingRef);
	function close() {
		setEditor(undefined);
		onDismissError();
	}
	function toggle(app: IntegrationApp) {
		void onSave({
			mode: "update",
			id: app.id,
			body: { version: app.version, enabled: !app.enabled },
		});
	}
	return (
		<Card>
			<CardHeader>
				<CardTitle
					render={
						<h2 ref={headingRef} tabIndex={-1}>
							Integration apps
						</h2>
					}
				/>
				<CardDescription>{scopeText[scope]}</CardDescription>
			</CardHeader>
			<CardContent className="grid gap-4">
				{state.status === "loading" && <Skeleton className="h-16" />}
				{state.status === "error" && <QueryErrorAlert title="We could not load apps" {...state} />}
				{state.status === "ready" && (
					<>
						{editor ? (
							<div key="form" ref={keepFocus}>
								<AppForm {...editor} pending={pending} onSave={onSave} onClose={close} />
							</div>
						) : (
							<div key="list" ref={keepFocus} className="grid gap-4">
								{state.apps.length === 0 ? (
									<p className="text-sm text-muted-foreground">No apps registered here.</p>
								) : (
									<ul className="divide-y">
										{state.apps.map((app) => {
											const provider = state.providers.find((option) => option.kind === app.kind);
											const inUse = app.connectionCount > 0 || app.signInCount > 0;
											return (
												<li
													key={app.id}
													ref={keepFocus}
													className="flex flex-wrap items-center justify-between gap-3 py-3"
												>
													<div className="min-w-0 space-y-1 text-sm">
														<div className="flex flex-wrap items-center gap-2">
															<span className="font-medium">{providerName(app.kind)}</span>
															{!app.enabled && <Badge variant="secondary">Disabled</Badge>}
														</div>
														<p className="break-all">{app.serverUrl}</p>
														<p className="break-all text-muted-foreground">
															Client ID {app.clientId}
														</p>
														<p className="text-muted-foreground">{uses(app)}</p>
														{inUse && (
															<p className="text-muted-foreground">
																You can remove this app when no connection or sign-in method uses
																it.
															</p>
														)}
													</div>
													<div className="flex flex-wrap gap-2">
														{provider && (
															<Button
																size="sm"
																variant="outline"
																disabled={pending}
																onClick={() => {
																	onDismissError();
																	setEditor({ provider, app });
																}}
															>
																Edit
															</Button>
														)}
														<Button
															size="sm"
															variant="outline"
															disabled={pending || (!app.enabled && !provider)}
															focusableWhenDisabled={pending}
															onClick={() => (app.enabled ? setDisable(app) : toggle(app))}
														>
															{app.enabled ? "Disable" : "Enable"}
														</Button>
														{!inUse && (
															<Button
																size="sm"
																variant="outline"
																disabled={pending}
																focusableWhenDisabled
																onClick={() => setRemoval(app)}
															>
																Remove
															</Button>
														)}
													</div>
												</li>
											);
										})}
									</ul>
								)}
								<div className="flex flex-wrap gap-2">
									{state.providers
										.filter((provider) => provider.serverUrls.length > 0)
										.map((provider) => (
											<Button
												key={provider.kind}
												size="sm"
												variant="outline"
												disabled={pending}
												onClick={() => {
													onDismissError();
													setEditor({ provider });
												}}
											>
												Register {providerName(provider.kind)} app
											</Button>
										))}
								</div>
							</div>
						)}
						{error !== undefined && (
							<p role="alert" className="text-sm text-destructive">
								{error}
							</p>
						)}
						<ConfirmDialog
							subject={disable}
							title={(app) => `Disable the ${providerName(app.kind)} app?`}
							description={(app) =>
								`${app.serverUrl} · ${app.clientId}. ${impact(app)} You can enable the app again.`
							}
							details={(app) =>
								app.connections.length > 0 && (
									<ul className="text-sm">
										{app.connections.map((connection) => (
											<li key={connection.connectionId}>
												Workspace {connection.workspaceId}, connection {connection.connectionId}
											</li>
										))}
									</ul>
								)
							}
							confirmLabel="Disable app"
							onConfirm={toggle}
							onClose={() => setDisable(null)}
							agentHidden
						/>
						<ConfirmDialog
							subject={removal}
							title={(app) => `Remove the ${providerName(app.kind)} app?`}
							description={(app) =>
								`${app.serverUrl} · ${app.clientId}. Hephaestus deletes its credentials.${relinking(app)} To use the app again, register it again.`
							}
							confirmLabel="Remove app"
							onConfirm={(app) => {
								void onSave({ mode: "remove", id: app.id });
							}}
							onClose={() => setRemoval(null)}
							agentHidden
						/>
					</>
				)}
			</CardContent>
		</Card>
	);
}
