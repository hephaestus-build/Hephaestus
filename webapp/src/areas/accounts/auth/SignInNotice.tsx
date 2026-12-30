import { cn } from "cn";

/** What a person must know before they sign in: Hephaestus is AI and can be wrong (ADR 0124). */
export function SignInNotice({ className }: { className?: string }) {
	return (
		<p className={cn("text-xs text-pretty text-muted-foreground", className)}>
			Hephaestus is an AI mentor and can make mistakes. If you sign in through a provider, it can
			share your name, username and email address with Hephaestus.
		</p>
	);
}
