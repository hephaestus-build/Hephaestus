import { cn } from "cn";

export function SignInNotice({ className }: { className?: string }) {
	return (
		<p className={cn("text-sm text-pretty text-muted-foreground", className)}>
			When you sign in, your provider shares your account ID with this server.
		</p>
	);
}
