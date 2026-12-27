import { useState } from "react";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";

import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { useFocusOnLeave } from "@/hooks/use-focus-on-leave";

import { EVIDENCE_GONE } from "./team-threads";

/**
 * Why the last withdrawal did not go through. `BUSY`: the request met another change in progress, and the same request
 * can succeed now. `REFUSED`: the server does not let this member withdraw, so trying again does not help.
 */
export type WithdrawVersionError = "BUSY" | "REFUSED" | "FAILED";

const ERROR_TEXT: Readonly<Record<WithdrawVersionError, string>> = {
	BUSY: "Another change is in progress, so the version was not withdrawn. Try again.",
	REFUSED: "You cannot withdraw this version.",
	// No claim about the version: an answer that was lost on its way can follow a withdrawal that the server made.
	FAILED: "We could not confirm the withdrawal. Try again.",
};

export interface WithdrawTeamVersionProps {
	versionNumber: number;
	/** The version's name where the page lists several, such as "Journey map, version 2". */
	versionTitle?: string;
	/** A withdrawal is in flight. */
	pending?: boolean;
	error?: WithdrawVersionError;
	/** The member confirmed. The version, its reviews and their discussions end for the whole team. */
	onWithdraw: () => void;
	/** The heading that takes focus when the withdrawn version takes this button off the page. */
	headingId: string;
}

/**
 * Takes a submitted version back for the whole team, after a confirmation that says what is deleted now, what is
 * deleted later and what stays. Any current member of the team may do it.
 */
export function WithdrawTeamVersion({
	versionNumber,
	versionTitle,
	pending = false,
	error,
	onWithdraw,
	headingId,
}: WithdrawTeamVersionProps) {
	const [confirming, setConfirming] = useState<string | null>(null);
	const keepFocusOnHeading = useFocusOnLeave(headingId);
	const idleLabel = versionTitle === undefined ? "Withdraw this version" : "Withdraw";
	return (
		<div className="flex flex-col items-start gap-2 sm:items-end">
			<Button
				ref={keepFocusOnHeading}
				variant="destructive-outline"
				size="sm"
				pending={pending}
				// In a list the visible word is short, so the name says which version the button withdraws.
				aria-label={versionTitle === undefined || pending ? undefined : `Withdraw ${versionTitle}`}
				data-agent-confirm="Withdraws this version for the whole team after you confirm."
				onClick={() => setConfirming(versionTitle ?? `version ${versionNumber}`)}
			>
				{pending ? "Withdrawing…" : idleLabel}
			</Button>
			{error !== undefined && !pending && (
				<Alert variant="destructive" className="max-w-sm">
					<AlertDescription>{ERROR_TEXT[error]}</AlertDescription>
				</Alert>
			)}
			<ConfirmDialog
				subject={confirming}
				title={(name) => `Withdraw ${name}?`}
				description="This withdraws the version for the whole team. You cannot undo this. Your team can submit a new version."
				details={() => <WhatAWithdrawalRemoves />}
				confirmLabel="Withdraw version"
				onConfirm={onWithdraw}
				onClose={() => setConfirming(null)}
			/>
		</div>
	);
}

/** The three lists name what the server does, in its order. A later cleanup has no promised time, so none is given. */
function WhatAWithdrawalRemoves() {
	return (
		<DescriptionList variant="stacked">
			<DescriptionListRow label="Deleted now">
				The submitted work with its title, preview and note, and what Hephaestus wrote to the team
				about it. Its reviews show “{EVIDENCE_GONE}”, and their discussions no longer open.
			</DescriptionListRow>
			<DescriptionListRow label="Deleted later">
				The observations, problems and feedback of its reviews. A cleanup runs every hour, and a
				review that is still running waits for a later one. Some technical copies stay for up to a
				day.
			</DescriptionListRow>
			<DescriptionListRow label="Stays">
				The team’s decisions with their notes, the messages that members wrote in the discussions,
				and what Hephaestus already said in a member’s own conversation.
			</DescriptionListRow>
		</DescriptionList>
	);
}
