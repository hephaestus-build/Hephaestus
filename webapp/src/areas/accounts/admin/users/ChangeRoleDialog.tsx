import { AlertCircle, ShieldCheck, ShieldOff } from "lucide-react";

import type { AdminAccountView } from "@/api/types.gen";
import { Alert, AlertDescription } from "@/components/ui/alert";
import {
	AlertDialog,
	AlertDialogAction,
	AlertDialogCancel,
	AlertDialogContent,
	AlertDialogDescription,
	AlertDialogFooter,
	AlertDialogHeader,
	AlertDialogMedia,
	AlertDialogTitle,
} from "@/components/ui/alert-dialog";
import { hasText } from "@/lib/text";

import { accountName, hasAdminRole, roleAction, type AdminScope } from "./account-labels";

export interface ChangeRoleDialogProps {
	/** The user whose role is being changed; `null` keeps the dialog closed. */
	user: AdminAccountView | null;
	scope: AdminScope;
	pending: boolean;
	/**
	 * Server refusal (e.g. last-admin 409) shown inline while the dialog is open. The dialog stays
	 * dismissible while saving; the page reports a refusal that settles after it closed (ADR 0027).
	 */
	errorMessage?: string;
	onOpenChange: (open: boolean) => void;
	onConfirm: () => void;
}

/** Confirm one role change. A person can hold both roles independently. */
export function ChangeRoleDialog({
	user,
	scope,
	pending,
	errorMessage,
	onOpenChange,
	onConfirm,
}: ChangeRoleDialogProps) {
	const granting = user === null || !hasAdminRole(user, scope);
	const action = roleAction(scope, granting);
	const Icon = granting ? ShieldCheck : ShieldOff;
	const name = accountName(user);

	return (
		<AlertDialog open={user !== null} onOpenChange={onOpenChange}>
			<AlertDialogContent>
				<AlertDialogHeader>
					<AlertDialogMedia>
						<Icon className={granting ? "text-destructive" : undefined} aria-hidden />
					</AlertDialogMedia>
					<AlertDialogTitle>{action}?</AlertDialogTitle>
					<AlertDialogDescription>
						<strong>{name}</strong> {roleEffect(scope, granting)} Workspace roles stay the same.
					</AlertDialogDescription>
				</AlertDialogHeader>
				{hasText(errorMessage) && (
					<Alert variant="destructive">
						<AlertCircle />
						<AlertDescription>{errorMessage}</AlertDescription>
					</Alert>
				)}
				<AlertDialogFooter>
					<AlertDialogCancel>Cancel</AlertDialogCancel>
					<AlertDialogAction
						pending={pending}
						variant={granting ? "destructive" : "default"}
						onClick={onConfirm}
					>
						{action}
					</AlertDialogAction>
				</AlertDialogFooter>
			</AlertDialogContent>
		</AlertDialog>
	);
}

function roleEffect(scope: AdminScope, granting: boolean) {
	if (scope === "organization") {
		return granting
			? "can manage people, sign-in methods and settings for this organization."
			: "loses organization admin access and must sign in again.";
	}
	return granting
		? "gets the Instance admin role and can manage the installation."
		: "loses instance admin access.";
}
