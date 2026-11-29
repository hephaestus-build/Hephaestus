import { ShieldCheckIcon } from "lucide-react";
import { useId } from "react";

import { HephaestusLogoMark } from "@/components/brand/HephaestusLogo";
import { Spinner } from "@/components/ui/spinner";
import { Button } from "~/components/common/Button";
import { Disclosure } from "~/components/common/Disclosure";
import { ExternalLink } from "~/components/common/ExternalLink";
import { InstanceSetupForm } from "~/components/options/InstanceSetupForm";

export type ConnectTarget = "hosted" | "custom";

export type ConnectState =
	| { status: "idle" }
	| { status: "pending"; target: ConnectTarget }
	| { status: "error"; target: ConnectTarget; message: string }
	| { status: "confirm-apex"; origin: string; webAppOrigin?: string };

export interface WelcomeCardProps {
	/** The hosted service offered first, as its host: `hephaestus.build`. */
	hostedHost: string;
	/** Adds the local web app address to the self-hosted form. */
	developmentBuild: boolean;
	state: ConnectState;
	/** Called from the click itself, so the handler can still ask Chrome for access. */
	onConnectHosted: () => void;
	onConnectApex: (input: { origin: string; webAppOrigin?: string }) => void;
	onConnectCustom: (input: { origin: string; webAppOrigin?: string }) => void;
	/** The extension's data handling notice; `docsOrigin` is the one origin it may point to. */
	privacyUrl: string;
	docsOrigin: string;
}

/**
 * The first thing a new user sees: what the extension is for, and one obvious way to start with the
 * hosted service. A self-hosted instance is the same flow behind a disclosure. Choosing only connects:
 * Chrome asks for the one address, and signing in is the next, separate step.
 */
export function WelcomeCard({
	hostedHost,
	developmentBuild,
	state,
	onConnectHosted,
	onConnectApex,
	onConnectCustom,
	privacyUrl,
	docsOrigin,
}: WelcomeCardProps) {
	const titleId = useId();
	const hostedErrorId = useId();
	const pending = state.status === "pending" ? state.target : undefined;
	const hostedError =
		state.status === "error" && state.target === "hosted" ? state.message : undefined;
	return (
		<section
			aria-labelledby={titleId}
			className="flex flex-col gap-6 rounded-2xl border border-border bg-card p-6 text-card-foreground shadow-xs sm:p-8"
		>
			<div className="flex flex-col gap-3">
				<HephaestusLogoMark className="size-12" />
				<h2 id={titleId} className="text-2xl font-semibold tracking-display">
					Practice reviews, in context
				</h2>
				<p className="max-w-prose text-base text-muted-foreground">
					The extension shows the practice review of each pull request, merge request or issue you
					open on GitHub or GitLab. It appears on the page, right after the description. It links to
					the comments Hephaestus posted for you and shows what the review concluded about your
					work. AI writes the review and can make mistakes, so check it against your work.
				</p>
			</div>
			<div className="flex flex-col gap-2">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-2">
					<Button
						variant="highlight"
						size="lg"
						disabled={pending !== undefined}
						aria-describedby={hostedError === undefined ? undefined : hostedErrorId}
						onClick={onConnectHosted}
					>
						{pending === "hosted" ? <Spinner /> : null}
						{pending === "hosted" ? "Connecting…" : "Connect to Hephaestus"}
					</Button>
					<span className="text-sm text-muted-foreground">{hostedHost}</span>
				</div>
				<p className="text-xs text-muted-foreground">
					Chrome asks you to let the extension reach {hostedHost}. You sign in next.
				</p>
				{hostedError === undefined ? null : (
					<p id={hostedErrorId} className="text-sm text-destructive" role="alert">
						{hostedError}
					</p>
				)}
			</div>
			{state.status === "confirm-apex" && (
				<div className="flex flex-col gap-2" role="status">
					<p>This workspace uses {new URL(state.origin).host} for sign-in and the API.</p>
					<Button
						onClick={() =>
							onConnectApex({ origin: state.origin, webAppOrigin: state.webAppOrigin })
						}
					>
						Connect to {new URL(state.origin).host}
					</Button>
				</div>
			)}
			<div className="flex gap-2.5 rounded-lg bg-muted/60 p-3.5 text-sm text-muted-foreground">
				<ShieldCheckIcon aria-hidden className="mt-0.5 size-4 shrink-0 text-highlight" />
				<p>
					On the sites you allow, the extension sends the address of each pull request, merge
					request or issue to your Hephaestus. It does this when you open the page, to find its
					practice review. It sends the address of a list row only when you select its Hephaestus
					button. It never sends the page’s content.{" "}
					<ExternalLink href={privacyUrl} allowedOrigin={docsOrigin}>
						How the extension handles data
					</ExternalLink>
				</p>
			</div>
			<Disclosure
				summary="Use a self-hosted instance"
				defaultOpen={state.status === "error" && state.target === "custom"}
				className="border-t border-border pt-4"
			>
				<div className="flex flex-col gap-3">
					<p className="text-sm text-muted-foreground">
						If your organization runs its own Hephaestus, connect to it instead. You can switch at
						any time.
					</p>
					<InstanceSetupForm
						developmentBuild={developmentBuild}
						state={
							state.status === "error" && state.target === "custom"
								? { status: "error", message: state.message }
								: { status: pending === "custom" ? "pending" : "idle" }
						}
						disabled={pending === "hosted"}
						onConnect={onConnectCustom}
					/>
				</div>
			</Disclosure>
		</section>
	);
}
