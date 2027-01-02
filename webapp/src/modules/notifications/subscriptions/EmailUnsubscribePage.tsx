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
	let title = "Unsubscribe from these emails?";
	let description =
		"Confirm to stop the optional emails that this link is for. Your other optional subscriptions and essential account emails stay as they are.";
	if (state.status === "invalid") {
		title = "Incomplete unsubscribe link";
		description = "This link is incomplete. Open the unsubscribe link from your email again.";
	} else if (state.status === "complete") {
		title = "Unsubscribe request processed";
		description =
			"If this link was active, its optional email subscription is now off. Your other optional subscriptions and essential account emails stay as they are.";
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
