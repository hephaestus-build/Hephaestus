import { useId, useState, useRef } from "react";
import type {
	CreateLoginProviderRequest,
	CreateOrganizationRequest,
	OrganizationView,
} from "@/api/types.gen";
import { PersonAvatar } from "@/components/ui/avatar";
import { Button } from "@/components/ui/button";
import { Field, FieldDescription, FieldError, FieldLabel } from "@/components/ui/field";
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
import { loginProvider, loginProviderChoices } from "@/integrations/login";
import { problemDetailOf } from "@/lib/problem-detail";

type Server = { type: CreateLoginProviderRequest["type"]; baseUrl: string };
type Candidate = {
	subject: string;
	username: string;
	name?: string | null;
	avatarUrl?: string | null;
};
export type OrganizationEnrollment = CreateOrganizationRequest & {
	signIn: CreateLoginProviderRequest;
	firstAdminSubject: string;
};
export type OrganizationEnrollmentFormProps = {
	pending: boolean;
	error?: string;
	onCancel: () => void;
	onLookup: (server: Server, username: string) => Promise<Candidate>;
	action:
		| { mode: "create"; onCreate: (body: OrganizationEnrollment) => void }
		| {
				mode: "assign";
				organization: OrganizationView;
				server: Server;
				onAssign: (subject: string) => void;
		  };
};

const choices = loginProviderChoices.filter(
	({ value }) => value === "GITHUB" || value === "GITLAB" || value === "OIDC",
);
const defaults = { GITHUB: "https://github.com", GITLAB: "https://gitlab.com", OIDC: "" };

export function OrganizationEnrollmentForm(props: OrganizationEnrollmentFormProps) {
	const label = useId();
	const [host, setHost] = useState(
		props.action.mode === "assign" ? props.action.organization.host : "",
	);
	const [name, setName] = useState("");
	const [server, setServer] = useState<Server>(
		props.action.mode === "assign"
			? props.action.server
			: { type: "GITHUB", baseUrl: defaults.GITHUB },
	);
	const [username, setUsername] = useState("");
	const [clientId, setClientId] = useState("");
	const [secret, setSecret] = useState("");
	const [subject, setSubject] = useState("");
	const [candidate, setCandidate] = useState<Candidate>();
	const [checking, setChecking] = useState(false);
	const [failure, setFailure] = useState<string>();
	const attempt = useRef(0);
	const oidc = server.type === "OIDC";
	const registrationId = server.type.toLowerCase();
	const selected = oidc ? subject : candidate?.subject;
	function clearAccount() {
		attempt.current += 1;
		setChecking(false);
		setFailure(undefined);
		setCandidate(undefined);
	}
	function changeServer(next: Server) {
		clearAccount();
		setServer(next);
		setUsername("");
		setSubject("");
		setClientId("");
		setSecret("");
	}
	async function lookup() {
		clearAccount();
		const current = attempt.current;
		setChecking(true);
		try {
			const user = await props.onLookup(server, username.trim());
			if (current === attempt.current) setCandidate(user);
		} catch (error) {
			if (current === attempt.current)
				setFailure(
					problemDetailOf(
						error,
						"We could not find this account. Check the username and try again.",
					),
				);
		} finally {
			if (current === attempt.current) setChecking(false);
		}
	}

	return (
		<form
			className="grid gap-5"
			onSubmit={(event) => {
				event.preventDefault();
				if (!selected?.trim() || props.pending) return;
				if (props.action.mode === "assign") {
					props.action.onAssign(selected);
					return;
				}
				props.action.onCreate({
					name: name.trim(),
					host: host.trim(),
					firstAdminSubject: selected,
					signIn: {
						...server,
						registrationId,
						displayName: loginProvider(server.type).name,
						clientId: clientId.trim(),
						clientSecret: secret,
					},
				});
			}}
		>
			{props.action.mode === "create" && (
				<>
					<Field>
						<FieldLabel>Organization name</FieldLabel>
						<Input
							value={name}
							onChange={(e) => setName(e.target.value)}
							maxLength={255}
							required
						/>
					</Field>
					<Field>
						<FieldLabel>Host name</FieldLabel>
						<Input
							value={host}
							onChange={(e) => setHost(e.target.value)}
							placeholder="north.example.org"
							maxLength={253}
							autoComplete="off"
							required
						/>
						<FieldDescription>
							Use a separate domain for this organization. Make sure it points to this installation.
						</FieldDescription>
					</Field>
					<Field>
						<FieldLabel id={label}>Sign-in method</FieldLabel>
						<Select
							items={choices}
							value={server.type}
							onValueChange={requireSelection((next) => {
								if (next === "GITHUB" || next === "GITLAB" || next === "OIDC")
									changeServer({ type: next, baseUrl: defaults[next] });
							})}
						>
							<SelectTrigger>
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-labelledby={label} />
						</Select>
					</Field>
					<Field>
						<FieldLabel>{oidc ? "Issuer URL" : "Server address"}</FieldLabel>
						<Input
							type="url"
							pattern="https://.*"
							value={server.baseUrl}
							onChange={(e) => changeServer({ ...server, baseUrl: e.target.value })}
							required
							maxLength={512}
							placeholder={loginProvider(server.type).baseUrl}
						/>
						<FieldError match="patternMismatch">Enter an HTTPS address.</FieldError>
						<FieldDescription>
							{oidc
								? "Use the issuer URL from the discovery document."
								: "For a self-hosted server, enter its HTTPS address."}
						</FieldDescription>
					</Field>
					{host.trim() !== "" && (
						<p className="text-sm text-muted-foreground">
							Register this redirect URL in the sign-in app.
							<br />
							<code className="break-all text-foreground">
								https://{host.trim()}/api/login/oauth2/code/{registrationId}
							</code>
						</p>
					)}
					<Field>
						<FieldLabel>Client ID</FieldLabel>
						<Input
							value={clientId}
							onChange={(e) => setClientId(e.target.value)}
							autoComplete="off"
							required
						/>
					</Field>
					<Field>
						<FieldLabel>Client secret</FieldLabel>
						<PasswordInput value={secret} onValueChange={setSecret} required autoComplete="off">
							<PasswordInputControl />
							<PasswordInputToggle aria-label="Show client secret" />
						</PasswordInput>
					</Field>
				</>
			)}
			<div className="grid gap-1">
				<h3 className="text-sm font-medium">First administrator</h3>
				<p className="text-sm break-words text-muted-foreground">
					The person gets administrator access when they sign in at{" "}
					{host.trim() || "the organization’s host"}. You can change the person until then.
				</p>
				{props.action.mode === "assign" && <p className="text-sm break-all">{server.baseUrl}</p>}
			</div>
			{oidc ? (
				<Field>
					<FieldLabel>Subject</FieldLabel>
					<Input
						required
						maxLength={255}
						value={subject}
						onChange={(event) => setSubject(event.target.value)}
						autoComplete="off"
					/>
					<FieldDescription>
						Ask the identity provider administrator for the person’s <code>sub</code> claim in the
						ID token for this app.
					</FieldDescription>
				</Field>
			) : (
				<>
					<Field>
						<FieldLabel>Username</FieldLabel>
						<Input
							autoComplete="off"
							required
							maxLength={255}
							value={username}
							onChange={(event) => {
								clearAccount();
								setUsername(event.target.value);
							}}
						/>
					</Field>
					<Button
						className="justify-self-start"
						variant="outline"
						type="button"
						disabled={!username.trim() || !server.baseUrl.trim() || props.pending}
						pending={checking}
						onClick={() => void lookup()}
					>
						Find account
					</Button>
					{failure && (
						<p role="alert" className="text-sm text-destructive">
							{failure}
						</p>
					)}
					{candidate && (
						<div role="status" className="flex items-center gap-3">
							<PersonAvatar
								person={{
									login: candidate.username,
									name: candidate.name,
									avatarUrl: candidate.avatarUrl,
								}}
							/>
							<div className="min-w-0 text-sm break-words">
								<p className="font-medium">{candidate.name ?? candidate.username}</p>
								<p className="text-muted-foreground">
									@{candidate.username} · ID {candidate.subject}
								</p>
							</div>
						</div>
					)}
				</>
			)}
			{props.error && (
				<p role="alert" className="text-sm text-destructive">
					{props.error}
				</p>
			)}
			<div className="flex flex-wrap justify-end gap-2">
				<Button type="button" variant="outline" onClick={props.onCancel}>
					Cancel
				</Button>
				<Button type="submit" disabled={!selected?.trim()} pending={props.pending}>
					{props.action.mode === "create" ? "Create organization" : "Change administrator"}
				</Button>
			</div>
		</form>
	);
}
