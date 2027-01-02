import { type ReactNode, useId } from "react";

import { LegalLinks } from "@/components/patterns/access/LegalLinks";
import { Button } from "@/components/ui/button";
import {
	Card,
	CardContent,
	CardDescription,
	CardFooter,
	CardHeader,
	CardTitle,
} from "@/components/ui/card";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";

export type EmailUnsubscribeState =
	| { status: "confirm" | "pending" | "error"; onConfirm: () => void }
	| { status: "complete" | "invalid" };

export interface EmailUnsubscribePageProps {
	back?: ReactNode;
	state: EmailUnsubscribeState;
}

export function EmailUnsubscribePage({ back, state }: EmailUnsubscribePageProps) {
	const headingId = useId();
	const confirmRef = useFocusOnLeave(headingId);
	const pending = state.status === "pending";
	let title = "Turn off connection alerts?";
	let description =
		"You’ll stop receiving email about workspace connections. You’ll still get account security notices.";
	if (state.status === "invalid") {
		title = "This link no longer works";
		description = "Sign in to check your connection alerts in Notification settings.";
	} else if (state.status === "complete") {
		title = "Connection alerts are off";
		description = "You’ll still get account security notices.";
	}

	return (
		<div className="mx-auto flex min-h-svh w-full max-w-lg flex-col justify-center gap-4 p-4">
			{back}
			<Card className="w-full">
				<CardHeader>
					<CardTitle
						render={
							<h1 id={headingId} tabIndex={-1}>
								{title}
							</h1>
						}
					/>
					<CardDescription aria-live="polite" aria-atomic="true">
						{description}
					</CardDescription>
				</CardHeader>
				{state.status === "error" && (
					<CardContent>
						<p role="alert" className="text-sm text-destructive">
							We could not confirm the result. You can safely try again.
						</p>
					</CardContent>
				)}
				{state.status === "invalid" && (
					<CardFooter>
						<Button render={<a href="/settings/notifications" />}>Notification settings</Button>
					</CardFooter>
				)}
				{"onConfirm" in state && (
					<CardFooter>
						<Button ref={confirmRef} pending={pending} onClick={state.onConfirm}>
							{pending ? "Unsubscribing…" : "Unsubscribe"}
						</Button>
					</CardFooter>
				)}
			</Card>
			<LegalLinks />
		</div>
	);
}
