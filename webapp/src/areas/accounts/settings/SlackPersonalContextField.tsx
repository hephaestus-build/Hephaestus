import { QueryErrorAlert } from "@/components/common/QueryErrorAlert";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Field, FieldContent, FieldDescription, FieldLabel } from "@/components/ui/field";
import { Switch } from "@/components/ui/switch";
import { formatDate } from "@/lib/dates";

/**
 * The version of the terms that this field shows. It changes only together with the words below, so
 * a grant always records the text the person read (ADR 0161).
 */
export const SLACK_PERSONAL_CONTEXT_TERMS_VERSION = 1;

/**
 * Why the last change did not apply. `notConnected`: the Slack account is not linked to this Slack
 * workspace, or Hephaestus is no longer installed there. `termsChanged`: the terms changed after the
 * page loaded.
 */
export type SlackPersonalContextProblem =
	| { kind: "notConnected" }
	| { kind: "termsChanged" }
	| { kind: "failed"; error: unknown };

export interface SlackPersonalContextFieldProps {
	/** Makes the field's ids unique on a page with one field per workspace. */
	workspaceSlug: string;
	slackWorkspaceName: string;
	granted: boolean;
	/** When the person turned it on; absent while it is off. */
	grantedAt?: Date;
	/** The version of the terms that Hephaestus holds as current. */
	currentTermsVersion: number;
	/** A change is on its way to the server. */
	pending: boolean;
	/**
	 * A workspace admin paused Slack: Hephaestus does not use the grant until Slack resumes, and only
	 * turning off is offered.
	 */
	paused?: boolean;
	problem?: SlackPersonalContextProblem;
	/** Turns it on, for the version of the terms that this field shows. */
	onGrant: (termsVersion: number) => void;
	onRevoke: () => void;
}

/**
 * The person's grant to use their personal context when they write to Hephaestus in a Slack DM. The
 * terms show next to the switch, so the person reads them before turning it on. Turning it off is one
 * action and always works.
 */
export function SlackPersonalContextField({
	workspaceSlug,
	slackWorkspaceName,
	granted,
	grantedAt,
	currentTermsVersion,
	pending,
	paused = false,
	problem,
	onGrant,
	onRevoke,
}: SlackPersonalContextFieldProps) {
	const id = `slack-personal-context-${workspaceSlug}`;
	const termsChanged =
		problem?.kind === "termsChanged" || currentTermsVersion > SLACK_PERSONAL_CONTEXT_TERMS_VERSION;
	return (
		<div className="space-y-3">
			<Field orientation="horizontal">
				<FieldContent>
					<FieldLabel htmlFor={id}>
						Use my personal context in Slack DMs with {slackWorkspaceName}
					</FieldLabel>
					<FieldDescription id={`${id}-state`}>
						{granted && grantedAt !== undefined ? `On since ${formatDate(grantedAt)}.` : "Off."}
					</FieldDescription>
					{/* Not a part of the terms below, which a grant records by their version. */}
					<FieldDescription id={`${id}-use`}>Hephaestus does not use this yet.</FieldDescription>
				</FieldContent>
				<Switch
					id={id}
					checked={granted}
					// Turning on needs the terms that the person can read here and Slack running; turning off
					// always works.
					disabled={!granted && (termsChanged || paused)}
					pending={pending}
					aria-busy={pending}
					aria-describedby={`${id}-state ${id}-use ${id}-terms`}
					data-agent-hidden
					data-agent-confirm={`Gives or withdraws your consent to use your personal context in your Slack DMs with ${slackWorkspaceName}.`}
					onCheckedChange={(checked, details) => {
						// The switch shows the saved grant: it moves when the server has the change.
						details.cancel();
						if (checked) {
							onGrant(SLACK_PERSONAL_CONTEXT_TERMS_VERSION);
						} else {
							onRevoke();
						}
					}}
				/>
			</Field>
			<div id={`${id}-terms`} className="space-y-2 text-sm text-muted-foreground">
				<p>
					When this is on, Hephaestus can use your personal context in its answers to your Slack
					DMs. That is your confirmed goals and agreements, your earlier decisions, the status and
					results of your recent requests, and how you like answers. It never uses your
					conversations in the app or the text of your private work.
				</p>
				<p>
					Slack keeps your DMs under its own retention rules, and the owners of the Slack workspace
					or organization can export them. Turning this off stops future use. It does not remove
					copies that Slack already has.
				</p>
				<p>
					This turns off when you leave this workspace, unlink Slack, or when the Hephaestus app is
					disconnected from Slack. You then turn it on again.
				</p>
			</div>
			{paused && granted && (
				<Alert>
					<AlertTitle>Slack is paused</AlertTitle>
					<AlertDescription>
						Slack is paused by your workspace admin. Hephaestus does not use your personal context
						until Slack resumes. You can still turn it off.
					</AlertDescription>
				</Alert>
			)}
			{termsChanged && (
				<Alert urgent={problem?.kind === "termsChanged"}>
					<AlertTitle>The terms changed</AlertTitle>
					<AlertDescription>
						Reload Hephaestus to read the new terms. Then you can turn this on.
					</AlertDescription>
				</Alert>
			)}
			{problem?.kind === "notConnected" && (
				// A failed turn-on reports here, so the alert speaks when it appears.
				<Alert urgent>
					<AlertTitle>Slack is not connected here</AlertTitle>
					<AlertDescription>
						Your Slack account is not linked to {slackWorkspaceName}, or Hephaestus is no longer
						installed there. Connect Slack, then try again.
					</AlertDescription>
				</Alert>
			)}
			{problem?.kind === "failed" && (
				<QueryErrorAlert title="Your change was not saved" error={problem.error} />
			)}
		</div>
	);
}
