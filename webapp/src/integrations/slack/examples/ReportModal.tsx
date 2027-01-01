import { cn } from "cn";
import { XIcon } from "lucide-react";
import type { Register } from "@/domain/integrations/contract/define-integration";
import { Avatar } from "@/integrations/slack/components/Avatar";
import { Button } from "@/integrations/slack/components/Button";
import { InputBlock } from "@/integrations/slack/components/InputBlock";
import { Option } from "@/integrations/slack/components/Option";
import { icon, portrait } from "@/integrations/slack/foundations/metrics";
import type { Person } from "@/integrations/slack/items/thread/Person";
import { Alert } from "./Alert";
import v from "./views.module.css";
import s from "@/integrations/slack/foundations/Colors.module.css";

export function ReportModal({
	app,
	phase = "writing",
	register = "native",
}: {
	app: Person;
	phase?: "writing" | "invalid" | "sending" | "discard" | "sent";
	register?: Register;
}) {
	const discard = phase === "discard";
	if (phase === "sent") {
		return <Alert level="success" text="You sent the report to #maps." />;
	}
	return (
		<div className={cn(s.root, s.surface, s.floating, v.modal)} data-register={register}>
			<div className={cn(s.row, v.dialogTitle)}>
				{!discard && (
					<>
						<Avatar person={app} size={register === "compact" ? portrait.reply : portrait.app} />
						<span className="sr-only">{app.name}</span>
					</>
				)}
				<strong className={s.grow}>{discard ? "Discard changes?" : "Report a map issue"}</strong>
				<XIcon aria-hidden size={icon.heading} />
			</div>
			{discard ? (
				<div>Your changes to this report will be lost.</div>
			) : (
				<>
					<InputBlock kind="select" label="Route" value="River route" />
					<InputBlock
						kind="multiline"
						label="What happened?"
						placeholder="Describe the issue"
						value={phase === "invalid" ? undefined : "The map lost my saved stops after a reload."}
						issue={phase === "invalid" ? "Enter a description." : undefined}
						hint="Include the stops you saved."
					/>
					<InputBlock kind="date" label="When did this happen?" value="June 9" optional />
					<Option
						label="Share in #maps"
						checked
						description="Everyone in the channel can read the report."
					/>
				</>
			)}
			<div className={v.end}>
				<Button label="Cancel" />
				{discard ? (
					<Button label="Discard" variant="danger" />
				) : (
					<Button
						label="Submit"
						variant="primary"
						state={phase === "sending" ? "loading" : "rest"}
					/>
				)}
			</div>
		</div>
	);
}
