import { useId, useState } from "react";
import { hasText } from "@/lib/text";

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
	PasswordInput,
	PasswordInputControl,
	PasswordInputToggle,
} from "@/components/ui/password-input";
import {
	requireSelection,
	Select,
	SelectContent,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";

import { initialLoginProvider, loginProvider, loginProviderChoices } from "@/domain/accounts/login";

const REGISTRATION_ID_PATTERN = String.raw`\s*[a-z][a-z0-9\-]{1,62}\s*`;
const IDENTIFIER_CLAIM_PATTERN = String.raw`\s*[A-Za-z0-9_.:\-]{1,64}\s*`;

function optionalFormText(data: FormData, name: string): string | undefined {
	const value = data.get(name);
	return typeof value === "string" ? value.trim() || undefined : undefined;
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
	const typeLabelId = useId();
	const [registrationId, setRegistrationId] = useState(editing?.registrationId ?? "");
	const [type, setType] = useState(editing?.type ?? initialLoginProvider());
	const [baseUrl, setBaseUrl] = useState(editing?.baseUrl ?? "");
	const [clientId, setClientId] = useState("");
	const [clientSecret, setClientSecret] = useState("");

	const registration = loginProvider(type);
	const providerTypes = isEdit
		? [
				{
					value: type,
					label:
						loginProviderChoices().find((choice) => choice.value === type)?.label ??
						registration.name,
				},
			]
		: loginProviderChoices().filter((item) => !loginProvider(item.value).managed);
	const {
		issuer: isOidc,
		workspaceId: isSlack,
		documents: isOutline,
		managed,
		perInstance: needsBaseUrl,
	} = registration;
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
				baseUrl: undefined,
				clientId: clientId.trim() || undefined,
				clientSecret: clientSecret.trim() || undefined,
				scopes,
				...(isOidc && identifierClaim !== initialIdentifierClaim && { identifierClaim }),
			};
			onUpdate(editing.registrationId, body);
			return;
		}
		const selected = loginProviderChoices().find((choice) => choice.value === type);
		if (!selected || managed) {
			return;
		}
		const body: CreateLoginProviderRequest = {
			registrationId: registrationId.trim(),
			type: selected.value,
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
				<DialogTitle>{isEdit ? "Edit sign-in provider" : "Add sign-in provider"}</DialogTitle>
				<DialogDescription>
					People can connect accounts in their settings. Slack and Outline cannot sign people in.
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
						The registration ID forms part of the redirect URI. You cannot change it later.
					</FieldDescription>
					<FieldError match="patternMismatch">
						Enter 2 to 63 lowercase letters, digits, or hyphens. Start with a letter.
					</FieldError>
				</Field>

				<Field>
					<FieldLabel id={typeLabelId}>Provider type</FieldLabel>
					<Select
						items={providerTypes}
						value={type}
						onValueChange={requireSelection((next) => {
							setType(next);
							setBaseUrl(loginProvider(next).initialUrl ?? "");
							setClientId("");
							setClientSecret("");
						})}
						disabled={isEdit}
					>
						<SelectTrigger>
							<SelectValue />
						</SelectTrigger>
						<SelectContent aria-labelledby={typeLabelId} />
					</Select>
					{hasText(registration.initialUrl) && (
						<FieldDescription>
							For GitHub Enterprise Server, replace {registration.initialUrl} with the server
							address. Register this callback URL in your app:{" "}
							<code className="break-all">{redirectUri}</code>
						</FieldDescription>
					)}
					{isSlack && (
						<FieldDescription>
							Use the same Slack app client ID and secret. Add the redirect URI to the app’s
							redirect URLs.
						</FieldDescription>
					)}
					{isOidc && (
						<FieldDescription>
							Register a confidential client. Use the authorization code flow with PKCE (S256), the
							scopes <code>openid profile email</code>, and this redirect URI:{" "}
							<code className="break-all">{redirectUri}</code>
						</FieldDescription>
					)}
					{managed && editing && (
						<FieldDescription>
							People can sign in with Figma. Register this redirect URI in your Figma app.{" "}
							<code className="break-all">{editing.redirectUri}</code>
						</FieldDescription>
					)}
					{isOutline && (
						<FieldDescription>
							Connecting Outline identifies the authors of documents. In Outline, create an OAuth
							app under <strong>Settings → Applications</strong> and register this redirect URI:{" "}
							<code className="break-all">{redirectUri}</code>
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

				{isEdit && !registration.recognized && hasText(baseUrl) && (
					<Field>
						<FieldLabel>Provider URL</FieldLabel>
						<Input value={baseUrl} disabled />
					</Field>
				)}
				{needsBaseUrl && (
					<Field>
						<FieldLabel>{isOidc ? "Issuer URL" : "Instance base URL"}</FieldLabel>
						<Input
							type="url"
							pattern="https://.*"
							value={baseUrl}
							onChange={(e) => setBaseUrl(e.target.value)}
							placeholder={registration.baseUrl}
							disabled={isEdit}
							required={!isEdit}
						/>
						<FieldDescription>
							{isOidc
								? "Use the HTTPS issuer URL in the provider’s discovery document. You cannot change it later."
								: "Enter the instance’s HTTPS address. You cannot change it later."}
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
					<PasswordInput
						value={clientSecret}
						onValueChange={setClientSecret}
						required={!isEdit}
						autoComplete="off"
					>
						<PasswordInputControl
							placeholder={isEdit ? "Leave blank to keep the current value" : ""}
						/>
						<PasswordInputToggle aria-label="Show client secret" />
					</PasswordInput>
					<FieldDescription>
						Hephaestus encrypts the secret. You cannot view it again after saving.
					</FieldDescription>
				</Field>

				<Field>
					<FieldLabel>Scopes</FieldLabel>
					<Input
						key={type}
						name="scopes"
						disabled={managed}
						defaultValue={editing?.scopes ?? undefined}
						placeholder={
							registration.scopes ?? "Leave blank to use the default for the provider type"
						}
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
