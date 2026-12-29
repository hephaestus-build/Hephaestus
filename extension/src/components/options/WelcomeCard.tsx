import { ShieldCheckIcon } from "lucide-react";
import { useId } from "react";

import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { Spinner } from "@/components/ui/spinner";
import { Button } from "~/components/common/Button";
import { Disclosure } from "~/components/common/Disclosure";
import { ExternalLink } from "~/components/common/ExternalLink";
import { InstanceSetupForm } from "~/components/options/InstanceSetupForm";
import { SupportedSites } from "~/components/options/SupportedSites";

export type ConnectTarget = "hosted" | "custom";

export type ConnectState =
	| { status: "idle" }
	| { status: "pending"; target: ConnectTarget }
	| { status: "error"; target: ConnectTarget; message: string };

export interface WelcomeCardProps {
	/** The hosted service offered first, as its host: `hephaestus.build`. */
	hostedHost: string;
	/** Adds the local web app address to the self-hosted form. */
	developmentBuild: boolean;
	state: ConnectState;
	/** Called from the click itself, so the handler can still ask Chrome for access. */
	onConnectHosted: () => void;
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
			className="flex flex-col gap-6 rounded-xl border border-border bg-card p-6 text-card-foreground shadow-sm sm:p-8"
		>
			<div className="flex flex-col gap-3">
				<HephaestusMark size={48} />
				<h2 id={titleId} className="text-2xl type-display">
					Bring your AI mentor to your work
				</h2>
				<SupportedSites />
				<p className="max-w-prose text-base text-muted-foreground">
					Ask Hephaestus to review a code change or issue. Open the comments it posted for you, then
					talk through the suggestions in the Hephaestus app. AI writes the review and can make
					mistakes, so check it against your work.
				</p>
			</div>
			<div className="flex flex-col gap-2">
				<div className="flex flex-wrap items-center gap-x-3 gap-y-2">
					<Button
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
			<div className="flex gap-2.5 rounded-lg bg-muted/60 p-3.5 text-sm text-muted-foreground">
				<ShieldCheckIcon aria-hidden className="mt-0.5 size-4 shrink-0" />
				<p>
					When you open a code change or issue on a site you allow, the extension sends its address
					to your Hephaestus instance. It uses the address to find the practice review. It never
					sends the page’s content.{" "}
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
