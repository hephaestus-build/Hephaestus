import { useState } from "react";

import type {
	CreateLoginProviderRequest,
	LoginProviderView,
	UpdateLoginProviderRequest,
} from "@/api/types.gen";
import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogForm,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
import { Input } from "@/components/ui/input";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";

type ProviderType = "GITHUB" | "GITLAB" | "OIDC" | "SLACK" | "OUTLINE" | "FIGMA";

const PROVIDER_TYPE_ITEMS: { value: ProviderType; label: string }[] = [
	{ value: "GITHUB", label: "GitHub" },
	{ value: "GITLAB", label: "GitLab / self-hosted GitLab" },
	{ value: "OIDC", label: "OpenID Connect (single sign-on)" },
	{ value: "SLACK", label: "Slack / Sign in with Slack" },
	{ value: "FIGMA", label: "Figma (connect-only)" },
	{ value: "OUTLINE", label: "Outline (connect-only)" },
];

const REGISTRATION_ID_PATTERN = String.raw`\s*[a-z][a-z0-9\-]{1,62}\s*`;
const IDENTIFIER_CLAIM_PATTERN = String.raw`\s*[A-Za-z0-9_.:\-]{1,64}\s*`;

function optionalFormText(data: FormData, name: string): string | undefined {
	const value = data.get(name);
	return typeof value === "string" ? value.trim() || undefined : undefined;
}

function scopesPlaceholder(type: ProviderType): string {
	if (type === "SLACK" || type === "OIDC") {
		return "openid profile email";
	}
	if (type === "OUTLINE") {
		return "read";
	}
	return "Leave blank to use the default for the provider type";
}

function baseUrlPlaceholder(type: ProviderType): string {
	if (type === "OIDC") {
		return "https://login.example.org/realms/example";
	}
	if (type === "OUTLINE") {
		return "https://outline.example.com";
	}
	return "https://gitlab.example.com";
}

function toProviderType(value: string | null | undefined): ProviderType {
	return PROVIDER_TYPE_ITEMS.find((item) => item.value === value)?.value ?? "GITLAB";
}

interface LoginProviderFormDialogProps {
	open: boolean;
	onOpenChange: (open: boolean) => void;
	editing: LoginProviderView | null;
	pending: boolean;
	onCreate: (body: CreateLoginProviderRequest) => void;
	onUpdate: (registrationId: string, body: UpdateLoginProviderRequest) => void;
}

export function LoginProviderFormDialog({
	open,
	onOpenChange,
	editing,
	pending,
	onCreate,
	onUpdate,
}: LoginProviderFormDialogProps) {
	return (
		<Dialog open={open} onOpenChange={onOpenChange}>
			<DialogContent className="sm:max-w-lg">
				{/* The popup unmounts on close and the key remounts on a change of record, so the fields
				    always start from `editing` and never need re-seeding in an effect. */}
				<ProviderForm
					key={editing?.registrationId ?? "new"}
					editing={editing}
					pending={pending}
					onCreate={onCreate}
					onUpdate={onUpdate}
					onCancel={() => onOpenChange(false)}
				/>
			</DialogContent>
		</Dialog>
	);
}

interface ProviderFormProps {
	editing: LoginProviderView | null;
	pending: boolean;
	onCreate: (body: CreateLoginProviderRequest) => void;
	onUpdate: (registrationId: string, body: UpdateLoginProviderRequest) => void;
	onCancel: () => void;
}

function ProviderForm({ editing, pending, onCreate, onUpdate, onCancel }: ProviderFormProps) {
	const isEdit = editing !== null;
	const [registrationId, setRegistrationId] = useState(editing?.registrationId ?? "");
	const [type, setType] = useState<ProviderType>(toProviderType(editing?.type));
	const [baseUrl, setBaseUrl] = useState(editing?.baseUrl ?? "");
	const [clientId, setClientId] = useState("");
	const [clientSecret, setClientSecret] = useState("");

	const needsBaseUrl = type === "GITLAB" || type === "OUTLINE" || type === "OIDC";
	const isSlack = type === "SLACK";
	const providerTypes = PROVIDER_TYPE_ITEMS.filter((item) => item.value !== "FIGMA" || isEdit);
	const isOutline = type === "OUTLINE";
	const isOidc = type === "OIDC";
	// The issuer keys every identity that the provider signed in, so the server refuses to change it.
	const baseUrlLocked = isEdit && isOidc;
	const initialIdentifierClaim = editing?.identifierClaim ?? "";

	const redirectUri =
		editing?.redirectUri ??
		`${window.location.origin}/api/login/oauth2/code/${registrationId.trim() || "<registration-id>"}`;

	const handleSubmit = (event: React.SubmitEvent<HTMLFormElement>) => {
		event.preventDefault();
		const data = new FormData(event.currentTarget);
		const displayName = optionalFormText(data, "displayName");
		const scopes = optionalFormText(data, "scopes");
		// Blank clears the claim on an edit, so an unchanged value is not sent at all.
		const identifierClaim = optionalFormText(data, "identifierClaim") ?? "";
		if (isEdit) {
			const body: UpdateLoginProviderRequest = {
				displayName,
				baseUrl: needsBaseUrl && !baseUrlLocked ? baseUrl.trim() || undefined : undefined,
				clientId: clientId.trim() || undefined,
				clientSecret: clientSecret.trim() || undefined,
				scopes,
				...(isOidc && identifierClaim !== initialIdentifierClaim && { identifierClaim }),
			};
			onUpdate(editing.registrationId, body);
			return;
		}
		const body: CreateLoginProviderRequest = {
			registrationId: registrationId.trim(),
			type,
			displayName,
			baseUrl: needsBaseUrl ? baseUrl.trim() || undefined : undefined,
			clientId: clientId.trim(),
			clientSecret: clientSecret.trim(),
			scopes,
			...(isOidc && identifierClaim !== "" && { identifierClaim }),
		};
		onCreate(body);
	};

	return (
		<DialogForm onSubmit={handleSubmit} noValidate={false}>
			<DialogHeader>
				<DialogTitle>{isEdit ? "Edit login provider" : "Add login provider"}</DialogTitle>
				<DialogDescription>
					Configure sign-in and connected-account providers. Slack, Outline, and Figma are
					connect-only: they appear in User settings, under Connected accounts, not on the public
					sign-in page.
				</DialogDescription>
			</DialogHeader>

			<DialogBody className="space-y-4 py-1">
				<Field>
					<FieldLabel>Registration ID</FieldLabel>
					<Input
						value={registrationId}
						onChange={(e) => setRegistrationId(e.target.value)}
						placeholder="gitlab-acme"
						pattern={REGISTRATION_ID_PATTERN}
						disabled={isEdit}
						required={!isEdit}
						autoComplete="off"
					/>
					<FieldDescription>
						The stable ID in the OAuth callback path. Use lowercase letters, digits, and hyphens.
						You cannot change it after you create the provider.
					</FieldDescription>
					<FieldError match="patternMismatch">
						Use lowercase letters, digits, and hyphens. Start with a letter.
					</FieldError>
				</Field>

				<Field>
					<FieldLabel id="lp-type-label">Provider type</FieldLabel>
					<Select
						items={providerTypes}
						value={type}
						onValueChange={(v) => setType(toProviderType(v))}
						disabled={isEdit}
					>
						<SelectTrigger>
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-labelledby="lp-type-label">
							{providerTypes.map((item) => (
								<SelectItem key={item.value} value={item.value}>
									{item.label}
								</SelectItem>
							))}
						</SelectContent>
					</Select>
					{isSlack && (
						<FieldDescription>
							Use the same Slack app client ID and secret. Add this provider’s redirect URI to the
							Slack app redirect URLs.
						</FieldDescription>
					)}
					{isOidc && (
						<FieldDescription>
							People sign in with this provider, and connect it in User settings. Register a
							confidential client that uses the authorization code flow with PKCE (S256), the scopes{" "}
							<code>openid profile email</code>, and this redirect URI:{" "}
							<code className="break-all">{redirectUri}</code>
						</FieldDescription>
					)}
					{type === "FIGMA" && editing && (
						<FieldDescription>
							Register this redirect URI in your Figma app.{" "}
							<code className="break-all">{editing.redirectUri}</code>
						</FieldDescription>
					)}
					{isOutline && (
						<FieldDescription>
							Outline is <strong>connect-only</strong>: users connect it in User settings so their
							documents are attributed to them. Nobody signs in to Hephaestus with it. Create an
							OAuth app in Outline under <strong>Settings → Applications</strong> and register this
							redirect URI: <code className="break-all">{redirectUri}</code>
						</FieldDescription>
					)}
				</Field>

				<Field>
					<FieldLabel>Display name</FieldLabel>
					<Input
						name="displayName"
						defaultValue={editing?.displayName ?? undefined}
						placeholder="Defaults to the registration ID"
					/>
				</Field>

				{needsBaseUrl && (
					<Field>
						<FieldLabel>{isOidc ? "Issuer URL" : "Instance base URL"}</FieldLabel>
						<Input
							type="url"
							pattern="https://.*"
							value={baseUrl}
							onChange={(e) => setBaseUrl(e.target.value)}
							placeholder={baseUrlPlaceholder(type)}
							disabled={baseUrlLocked}
							required={!isEdit}
						/>
						<FieldDescription>
							{isOidc
								? "HTTPS only. The issuer that the provider’s discovery document names. You cannot change it after you create the provider."
								: "HTTPS only. GitHub and Slack are always at a fixed host, so this field applies to self-hosted GitLab and Outline instances."}
						</FieldDescription>
						<FieldError match="patternMismatch">Enter an HTTPS URL.</FieldError>
					</Field>
				)}

				<Field>
					<FieldLabel>Client ID</FieldLabel>
					<Input
						value={clientId}
						onChange={(e) => setClientId(e.target.value)}
						placeholder={isEdit ? "Leave blank to keep the current value" : ""}
						required={!isEdit}
						autoComplete="off"
					/>
				</Field>

				<Field>
					<FieldLabel>Client secret</FieldLabel>
					<Input
						type="password"
						value={clientSecret}
						onChange={(e) => setClientSecret(e.target.value)}
						placeholder={isEdit ? "Leave blank to keep the current value" : ""}
						required={!isEdit}
						autoComplete="off"
					/>
					<FieldDescription>
						Hephaestus stores it encrypted and never shows it again after you save.
					</FieldDescription>
				</Field>

				<Field>
					<FieldLabel>Scopes</FieldLabel>
					<Input
						name="scopes"
						disabled={type === "FIGMA"}
						defaultValue={editing?.scopes ?? undefined}
						placeholder={scopesPlaceholder(type)}
					/>
				</Field>

				{isOidc && (
					<Field>
						<FieldLabel>Identifier claim</FieldLabel>
						<Input
							name="identifierClaim"
							defaultValue={initialIdentifierClaim}
							pattern={IDENTIFIER_CLAIM_PATTERN}
							autoComplete="off"
						/>
						<FieldDescription>
							Optional. Enter the name of the claim that carries the identifier in the ID token.
						</FieldDescription>
						<FieldError match="patternMismatch">
							Use 1 to 64 letters, digits, underscores, periods, colons, or hyphens.
						</FieldError>
					</Field>
				)}
			</DialogBody>

			<DialogFooter>
				<Button type="button" variant="outline" onClick={onCancel}>
					Cancel
				</Button>
				<Button type="submit" disabled={pending}>
					{isEdit ? "Save changes" : "Add provider"}
				</Button>
			</DialogFooter>
		</DialogForm>
	);
}
